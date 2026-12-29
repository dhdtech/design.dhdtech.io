;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns backend-tests.mcp-token-auth-test
  (:require
   [app.common.uuid :as uuid]
   [app.config :as cf]
   [app.db :as db]
   [app.http :as-alias http]
   [app.http.access-token :as actoken]
   [app.rpc.commands.access-token :as access-token]
   [app.tokens :as tokens]
   [backend-tests.helpers :as th]
   [clojure.test :as t]))

(t/use-fixtures :once th/state-init)
(t/use-fixtures :each th/database-reset)

(t/deftest decode-token-accepts-mcp-token
  (let [prof   (th/create-profile* 1 {:is-active true})
        atoken (db/tx-run! th/*system* access-token/create-access-token
                           (:id prof) "mcp" nil "mcp")
        claims (actoken/decode-token th/*system* (:token atoken))]
    (t/is (some? claims))
    (t/is (= (:id atoken) (:tid claims)))
    (t/is (= "urn:penpot:mcp-token" (:iss claims)))))

(t/deftest decode-token-accepts-regular-access-token
  (let [prof   (th/create-profile* 1 {:is-active true})
        atoken (db/tx-run! th/*system* access-token/create-access-token
                           (:id prof) "regular" nil nil)
        claims (actoken/decode-token th/*system* (:token atoken))]
    (t/is (some? claims))
    (t/is (= (:id atoken) (:tid claims)))
    (t/is (= "access-token" (:iss claims)))))

(t/deftest decode-token-rejects-unknown-issuer
  (let [prof  (th/create-profile* 1 {:is-active true})
        token (tokens/generate th/*system* {:iss "something-else"
                                            :uid (:id prof)
                                            :tid (uuid/next)})]
    (t/is (nil? (actoken/decode-token th/*system* token)))))

(t/deftest authz-skips-expired-mcp-token
  (let [prof   (th/create-profile* 1 {:is-active true})
        atoken (db/tx-run! th/*system* access-token/create-access-token
                           (:id prof) "mcp" "-1h" "mcp")
        claims (actoken/decode-token th/*system* (:token atoken))]
    (with-redefs [cf/flags #{:mcp}]
      (let [handler  (#'actoken/wrap-authz identity th/*system*)
            response (handler {::http/auth-data {:type :token
                                                 :token (:token atoken)
                                                 :claims claims}})]
        (t/is (nil? (::actoken/profile-id response)))))))

(t/deftest authz-injects-profile-for-mcp-token-when-mcp-flag-on
  (let [prof   (th/create-profile* 1 {:is-active true})
        atoken (db/tx-run! th/*system* access-token/create-access-token
                           (:id prof) "mcp" nil "mcp")]
    (with-redefs [cf/flags #{:mcp}]
      (let [handler  (#'actoken/wrap-authz identity th/*system*)
            response (handler {::http/auth-data {:type :token
                                                 :token (:token atoken)
                                                 :claims {:tid (:id atoken)}}})]
        (t/is (= (:id prof) (::actoken/profile-id response)))
        (t/is (= "mcp" (::actoken/type response)))))))

(t/deftest authz-skips-mcp-token-when-mcp-flag-off
  (let [prof   (th/create-profile* 1 {:is-active true})
        atoken (db/tx-run! th/*system* access-token/create-access-token
                           (:id prof) "mcp" nil "mcp")]
    (with-redefs [cf/flags #{}]
      (let [handler  (#'actoken/wrap-authz identity th/*system*)
            response (handler {::http/auth-data {:type :token
                                                 :token (:token atoken)
                                                 :claims {:tid (:id atoken)}}})]
        (t/is (nil? (::actoken/profile-id response)))))))

(t/deftest authz-still-injects-profile-for-regular-access-token
  (let [prof   (th/create-profile* 1 {:is-active true})
        atoken (db/tx-run! th/*system* access-token/create-access-token
                           (:id prof) "regular" nil nil)]
    (with-redefs [cf/flags #{:access-tokens}]
      (let [handler  (#'actoken/wrap-authz identity th/*system*)
            response (handler {::http/auth-data {:type :token
                                                 :token (:token atoken)
                                                 :claims {:tid (:id atoken)}}})]
        (t/is (= (:id prof) (::actoken/profile-id response)))))))

(t/deftest authz-skips-regular-access-token-when-mcp-only-flag-on
  (let [prof   (th/create-profile* 1 {:is-active true})
        atoken (db/tx-run! th/*system* access-token/create-access-token
                           (:id prof) "regular" nil nil)]
    (with-redefs [cf/flags #{:mcp}]
      (let [handler  (#'actoken/wrap-authz identity th/*system*)
            response (handler {::http/auth-data {:type :token
                                                 :token (:token atoken)
                                                 :claims {:tid (:id atoken)}}})]
        (t/is (nil? (::actoken/profile-id response)))))))
