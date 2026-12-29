;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns app.handlers.capture
  "Capture a screenshot of an external http(s) URL."
  (:require
   ["node:dns/promises" :as dns]
   ["node:net" :as net]
   [app.auth :as auth]
   [app.browser :as bw]
   [app.common.exceptions :as ex]
   [app.common.logging :as l]
   [app.common.spec :as us]
   [app.handlers.resources :as rsc]
   [app.util.shell :as sh]
   [cljs.spec.alpha :as s]
   [cuerdas.core :as str]
   [promesa.core :as p]))

(def ^:private default-viewport-width 1280)
(def ^:private default-viewport-height 800)
(def ^:private min-viewport 320)
(def ^:private max-viewport 4096)
(def ^:private max-delay-ms 30000)

(def ^:private url-rx
  #"(?i)^https?://[^\s/?#]+(?:[/?#][^\s]*)?$")

(defn- valid-url?
  [url]
  (boolean (and (string? url)
                (re-matches url-rx (str/trim url)))))

;; --- SSRF protection

(defn- strip-ipv6-brackets
  [host]
  (if (and (str/starts-with? host "[")
           (str/ends-with? host "]"))
    (subs host 1 (dec (count host)))
    host))

(defn- parse-ipv4
  [address]
  (let [octets (mapv #(js/parseInt % 10) (vec (array-seq (.split address "."))))]
    (when (and (= 4 (count octets))
               (every? #(and (not (js/isNaN %)) (<= 0 % 255)) octets))
      octets)))

(defn- parse-ipv6-groups
  [part]
  (if (str/blank? part)
    []
    (mapv (fn [group]
            (let [n (js/parseInt group 16)]
              (when (or (js/isNaN n) (not (<= 0 n 0xffff)))
                (throw (js/Error. "invalid IPv6 group")))
              n))
          (vec (array-seq (.split part ":"))))))

(defn- replace-ipv4-tail
  [s]
  (if (str/includes? s ".")
    (let [idx    (.lastIndexOf s ":")
          head   (subs s 0 idx)
          tail   (subs s (inc idx))
          octets (parse-ipv4 tail)]
      (when-not octets
        (throw (js/Error. "invalid IPv4-mapped tail")))
      (str head ":"
           (.toString (bit-or (bit-shift-left (nth octets 0) 8) (nth octets 1)) 16)
           ":"
           (.toString (bit-or (bit-shift-left (nth octets 2) 8) (nth octets 3)) 16)))
    s))

(defn- parse-ipv6
  [address]
  (try
    (let [zone-idx (.indexOf address "%")
          address  (if (>= zone-idx 0) (subs address 0 zone-idx) address)
          address  (replace-ipv4-tail address)
          parts    (vec (array-seq (.split address "::")))]
      (if (= 1 (count parts))
        (let [groups (parse-ipv6-groups (first parts))]
          (when (= 8 (count groups))
            groups))
        (let [[left right]  parts
              left-groups   (parse-ipv6-groups left)
              right-groups  (parse-ipv6-groups right)
              missing       (- 8 (+ (count left-groups) (count right-groups)))]
          (when (>= missing 1)
            (into (vec left-groups)
                  (concat (repeat missing 0) right-groups))))))
    (catch :default _ nil)))

(defn- blocked-ipv4?
  [[a b c]]
  (or (= a 0)
      (= a 10)
      (= a 127)
      (and (= a 100) (<= 64 b 127))
      (and (= a 169) (= b 254))
      (and (= a 172) (<= 16 b 31))
      (and (= a 192) (= b 168))
      (and (= a 192) (= b 0) (or (= c 0) (= c 2)))
      (and (= a 198) (or (<= 18 b 19) (and (= b 51) (= c 100))))
      (and (= a 203) (= b 0) (= c 113))
      (>= a 224)))

(defn- blocked-ipv6?
  [[w0 w1 w2 w3 w4 w5 w6 w7 :as words]]
  (let [all-zero?  (every? zero? words)
        loopback?  (and (every? zero? [w0 w1 w2 w3 w4 w5 w6]) (= w7 1))
        v4-mapped? (and (every? zero? [w0 w1 w2 w3 w4]) (= w5 0xffff))
        v4-compat? (every? zero? [w0 w1 w2 w3 w4 w5])]
    (or all-zero?
        loopback?
        v4-compat?
        (= (bit-and w0 0xff00) 0xff00)
        (= (bit-and w0 0xffc0) 0xfe80)
        (= (bit-and w0 0xfe00) 0xfc00)
        (and (= w0 0x0064) (= w1 0xff9b))
        (= w0 0x2002)
        (and (= w0 0x2001) (= w1 0x0000))
        (and v4-mapped?
             (blocked-ipv4?
              [(unsigned-bit-shift-right w6 8) (bit-and w6 0xff)
               (unsigned-bit-shift-right w7 8) (bit-and w7 0xff)])))))

(defn blocked-address?
  "True when `address` is an IP literal in a blocked range."
  [address]
  (let [address (strip-ipv6-brackets (str address))
        version (net/isIP address)]
    (case version
      4 (boolean (when-let [octets (parse-ipv4 address)]
                   (blocked-ipv4? octets)))
      6 (boolean (when-let [words (parse-ipv6 address)]
                   (blocked-ipv6? words)))
      false)))

(defn- blocked-hostname?
  [host]
  (let [host (str/lower (strip-ipv6-brackets host))]
    (or (str/blank? host)
        (= host "localhost")
        (str/ends-with? host ".localhost")
        (str/ends-with? host ".internal")
        (str/ends-with? host ".local"))))

(defn- url-host
  [url]
  (try
    (-> (.-hostname (js/URL. url))
        (str/lower)
        (strip-ipv6-brackets))
    (catch :default _
      (ex/raise :type :validation
                :code :invalid-url
                :hint "url must be an absolute http or https url"))))

(defn- validate-literal-host!
  [host]
  (when (blocked-hostname? host)
    (ex/raise :type :validation
              :code :ssrf-blocked-target
              :hint "url target is not allowed"))
  (when (and (pos? (net/isIP host))
             (blocked-address? host))
    (ex/raise :type :validation
              :code :ssrf-blocked-target
              :hint "url target is not allowed")))

(defn resolve-host
  "Resolves a hostname to all of its IP addresses. Stubbed in tests."
  [host]
  (-> (dns/lookup host #js {:all true})
      (p/then (fn [results]
                (mapv #(.-address ^js %) (array-seq results))))))

(defn validate-url!
  "Validates a capture URL against the SSRF blocklist, resolving hostnames
   before navigation. Resolves to the trimmed URL or rejects with validation."
  [url]
  (p/then (p/resolved nil)
          (fn [_]
            (let [trimmed (str/trim (str url))]
              (when-not (valid-url? trimmed)
                (ex/raise :type :validation
                          :code :invalid-url
                          :hint "url must be an absolute http or https url"))
              (let [host (url-host trimmed)]
                (validate-literal-host! host)
                (if (pos? (net/isIP host))
                  trimmed
                  (-> (resolve-host host)
                      (p/then (fn [addresses]
                                (when (or (nil? addresses) (empty? addresses))
                                  (ex/raise :type :validation
                                            :code :ssrf-blocked-target
                                            :hint "url host could not be resolved"))
                                (when (some blocked-address? addresses)
                                  (ex/raise :type :validation
                                            :code :ssrf-blocked-target
                                            :hint "url target is not allowed"))
                                trimmed))
                      (p/catch (fn [cause]
                                 (if (= :validation (:type (ex-data cause)))
                                   (p/rejected cause)
                                   (ex/raise :type :validation
                                             :code :ssrf-blocked-target
                                             :hint "url host could not be resolved")))))))))))

(s/def ::url ::us/string)
(s/def ::viewport-width
  (s/and ::us/integer #(<= min-viewport % max-viewport)))
(s/def ::viewport-height
  (s/and ::us/integer #(<= min-viewport % max-viewport)))
(s/def ::full-page? ::us/boolean)
(s/def ::delay-ms
  (s/and ::us/integer #(<= 0 % max-delay-ms)))

(s/def ::params
  (s/keys :req-un [::url]
          :opt-un [::viewport-width ::viewport-height ::full-page? ::delay-ms]))

(defn conform-params
  [params]
  (when-not (valid-url? (:url params))
    (ex/raise :type :validation
              :code :invalid-url
              :hint "url must be an absolute http or https url"))
  (let [url (str/trim (:url params))]
    (validate-literal-host! (url-host url))
    (let [params (us/conform ::params (assoc params :url url))]
      (merge {:viewport-width default-viewport-width
              :viewport-height default-viewport-height
              :full-page? false
              :delay-ms 0}
             params))))

(defn- prepare-options
  [viewport-width viewport-height]
  #js {:screen #js {:width viewport-width
                    :height viewport-height}
       :viewport #js {:width viewport-width
                      :height viewport-height}
       :locale "en-US"
       :deviceScaleFactor 1
       :userAgent bw/default-user-agent})

(defn- allowed-scheme?
  [url]
  (try
    (contains? #{"http:" "https:"} (.-protocol (js/URL. url)))
    (catch :default _ false)))

(defn install-request-guard!
  "Installs a Playwright route guard that validates every request URL before
   it is sent, covering redirect hops and subresources."
  [page blocked]
  (.route ^js page "**/*"
          (fn [route request]
            (let [url (.url ^js request)]
              (if (allowed-scheme? url)
                (-> (validate-url! url)
                    (p/then (fn [_] (.continue ^js route)))
                    (p/catch (fn [cause]
                               (reset! blocked cause)
                               (-> (.abort ^js route)
                                   (p/catch (fn [_] nil))))))
                (.continue ^js route))))))

(defn- navigate!
  [page url blocked]
  (p/catch (bw/nav! page url {:wait-until "networkidle" :timeout 20000})
           (fn [cause]
             (if @blocked
               (p/rejected @blocked)
               (do
                 (l/warn :hint "networkidle navigation failed; retrying with load"
                         :url url :cause (ex-message cause))
                 (p/catch (bw/nav! page url {:wait-until "load" :timeout 20000})
                          (fn [cause]
                            (if @blocked
                              (p/rejected @blocked)
                              (p/rejected cause)))))))))

(defn capture-page!
  [page {:keys [url full-page? delay-ms]}]
  (let [blocked (atom nil)]
    (p/let [_ (install-request-guard! page blocked)
            _ (navigate! page url blocked)
            _ (when @blocked (p/rejected @blocked))
            _ (when (pos? delay-ms)
                (bw/sleep page delay-ms))
            _ (bw/wait-for-fonts page)
            _ (when @blocked (p/rejected @blocked))]
      (bw/screenshot page {:type :png :full-page? full-page?}))))

(defn- read-u32-be
  [bytes offset]
  (bit-or (bit-shift-left (aget bytes offset) 24)
          (bit-shift-left (aget bytes (+ offset 1)) 16)
          (bit-shift-left (aget bytes (+ offset 2)) 8)
          (aget bytes (+ offset 3))))

(defn- png-dimensions
  [bytes]
  (when (and bytes
             (>= (.-length ^js bytes) 24)
             (= 137 (aget bytes 0))
             (= 80 (aget bytes 1))
             (= 78 (aget bytes 2))
             (= 71 (aget bytes 3))
             (= 13 (aget bytes 4))
             (= 10 (aget bytes 5))
             (= 26 (aget bytes 6))
             (= 10 (aget bytes 7))
             (= 73 (aget bytes 12))
             (= 72 (aget bytes 13))
             (= 68 (aget bytes 14))
             (= 82 (aget bytes 15)))
    {:width (read-u32-be bytes 16)
     :height (read-u32-be bytes 20)}))

(defn capture!
  [auth-token {:keys [url viewport-width viewport-height full-page? delay-ms]}]
  (p/let [_        (validate-url! url)
          bytes    (bw/exec! (prepare-options viewport-width viewport-height)
                             (fn [page]
                               (capture-page! page {:url url
                                                    :full-page? full-page?
                                                    :delay-ms delay-ms})))
          resource (rsc/create :png "capture")]
    (->> (sh/write-file! (:path resource) bytes)
         (p/mcat (fn [_] (rsc/upload-resource auth-token resource)))
         (p/fmap (fn [uploaded]
                   (let [{:keys [width height]}
                         (or (png-dimensions bytes)
                             {:width viewport-width
                              :height viewport-height})]
                     {:uri (:uri uploaded)
                      :width width
                      :height height
                      :mime-type "image/png"}))))))

(defn capture-handler
  [{:keys [:request/auth-token :request/params] :as exchange}]
  (->> (auth/require-profile-id auth-token)
       (p/mcat (fn [_profile-id]
                 (let [params (conform-params params)]
                   (capture! auth-token params))))
       (p/fmap (fn [result]
                 (assoc exchange :response/body result)))))
