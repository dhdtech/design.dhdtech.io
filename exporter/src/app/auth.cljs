;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns app.auth
  "Resolves the caller's token to a real profile id.

  Tokens are either access tokens (`Authorization: Token <token>`) or session
  tokens (`Cookie auth-token=<token>`). The token goes to the backend's
  `get-profile` command, which answers with the anonymous profile
  (`uuid/zero`) when it is not valid.

  Results are memoized briefly, so a burst of export calls from one client is
  one round trip rather than one per request."
  (:require
   ["undici" :as http]
   [app.common.exceptions :as ex]
   [app.common.logging :as l]
   [app.common.transit :as t]
   [app.common.uri :as u]
   [app.common.uuid :as uuid]
   [app.config :as cf]
   [promesa.core :as p]))

(def ^:private cache-ttl-ms 60000)

(defonce ^:private cache (atom {}))

(defn- put-in-cache
  "Stores the resolution by token and removes expired entries.
  Without cleanup, long-lived exporters accumulate stale entries"
  [cache token auth now]
  (-> (into {} (remove (fn [[_ {:keys [expires-at]}]] (<= expires-at now))) cache)
      (assoc token {:auth auth
                    :expires-at (+ now cache-ttl-ms)})))

(defn auth-headers
  "Auth headers for backend RPC calls: access tokens use `Authorization: Token`,
  session tokens keep `Authorization: Bearer`."
  [token auth-type]
  (if (= :token auth-type)
    #js {"Authorization" (str "Token " token)}
    #js {"Authorization" (str "Bearer " token)}))

(defn asset-headers
  "Auth headers for `/assets/*`. Access tokens use `Authorization: Token`;
  session tokens use Cookie, not Bearer: those endpoints redirect to a
  presigned S3/minio URL, and a Bearer header makes S3 400 (\"multiple
  authentication types\")."
  [token auth-type]
  (if (= :token auth-type)
    (js/Object.assign #js {"X-Shared-Key" (str "exporter " cf/management-key)}
                      (auth-headers token auth-type))
    #js {"X-Shared-Key" (str "exporter " cf/management-key)
         "Cookie"       (str "auth-token=" token)}))

(defn- rpc-uri
  []
  (-> (cf/get-internal-uri)
      (u/ensure-path-slash)
      (u/join "api/rpc/command/get-profile")
      (str)))

(defn- fetch-profile-id
  [token auth-type]
  (let [uri     (rpc-uri)
        headers (js/Object.assign #js {"Content-Type" "application/transit+json"}
                                  (asset-headers token auth-type))]
    (->> (p/do (http/fetch uri #js {:method "POST" :headers headers :body (t/encode-str {})}))
         (p/mcat (fn [^js resp]
                   (if (= 200 (.-status resp))
                     (.text resp)
                     (p/resolved nil))))
         (p/fmap (fn [body]
                   (some-> body t/decode-str :id)))
         (p/merr (fn [cause]
                   (l/warn :hint "unable to resolve auth profile" :uri uri :cause cause)
                   (p/resolved nil))))))

(defn- valid-profile-id
  [profile-id]
  (when (and profile-id (not= uuid/zero profile-id))
    profile-id))

(defn- fetch-auth
  [token]
  (->> (fetch-profile-id token :token)
       (p/mcat (fn [profile-id]
                 (if-let [profile-id (valid-profile-id profile-id)]
                   (p/resolved {:profile-id profile-id :type :token})
                   (->> (fetch-profile-id token :session)
                        (p/fmap (fn [profile-id]
                                  (when-let [profile-id (valid-profile-id profile-id)]
                                    {:profile-id profile-id
                                     :type :session})))))))))

(defn resolve-auth
  "Promise of `{:profile-id uuid :type :token|:session}` for a valid access or
  session token, or nil for an anonymous or absent session."
  [token]
  (if (nil? token)
    (p/resolved nil)
    (let [{:keys [auth expires-at]} (get @cache token)]
      (if (and expires-at (> expires-at (js/Date.now)))
        (p/resolved auth)
        (->> (fetch-auth token)
             (p/fmap (fn [auth]
                       (swap! cache put-in-cache token auth (js/Date.now))
                       auth)))))))

(defn resolve-profile-id
  "Promise of the authenticated profile id, or nil for an anonymous or absent
  session."
  [token]
  (->> (resolve-auth token)
       (p/fmap :profile-id)))

(defn require-profile-id
  "Like `resolve-profile-id`, but rejects anonymous callers."
  [token]
  (->> (resolve-profile-id token)
       (p/mcat (fn [profile-id]
                 (if profile-id
                   (p/resolved profile-id)
                   (ex/raise :type :authentication
                             :code :authentication-required
                             :hint "no valid session for this request"))))))

(defn check-owner!
  "Raises unless `profile-id` owns `job`."
  [job profile-id]
  (when (or (nil? job)
            (not= (str (:profile-id job)) (str profile-id)))
    (ex/raise :type :not-found
              :code :object-not-found
              :hint "job does not exist"))
  job)
