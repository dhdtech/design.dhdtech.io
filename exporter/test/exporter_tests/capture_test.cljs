;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns exporter-tests.capture-test
  (:require
   [app.auth :as auth]
   [app.browser :as bw]
   [app.common.uuid :as uuid]
   [app.handlers.capture :as capture]
   [app.handlers.resources :as rsc]
   [app.util.shell :as sh]
   [cljs.test :as t :include-macros true]
   [promesa.core :as p]))

(defn- png-bytes
  [width height]
  (let [bytes (js/Uint8Array. 24)]
    (doseq [[i v] [[0 137] [1 80] [2 78] [3 71]
                   [4 13] [5 10] [6 26] [7 10]
                   [12 73] [13 72] [14 68] [15 82]
                   [16 (bit-and (bit-shift-right width 24) 0xff)]
                   [17 (bit-and (bit-shift-right width 16) 0xff)]
                   [18 (bit-and (bit-shift-right width 8) 0xff)]
                   [19 (bit-and width 0xff)]
                   [20 (bit-and (bit-shift-right height 24) 0xff)]
                   [21 (bit-and (bit-shift-right height 16) 0xff)]
                   [22 (bit-and (bit-shift-right height 8) 0xff)]
                   [23 (bit-and height 0xff)]]]
      (aset bytes i v))
    bytes))

(defn- install-stubs!
  [png]
  (let [orig-exec         bw/exec!
        orig-upload       rsc/upload-resource
        orig-auth         auth/require-profile-id
        orig-write        sh/write-file!
        orig-resolve-host capture/resolve-host
        page              #js {:goto            (fn [_ _] (p/resolved nil))
                               :route           (fn [& _] (p/resolved nil))
                               :waitForFunction (fn [& _] (p/resolved true))
                               :screenshot      (fn [& _] (p/resolved png))}]
    (set! bw/exec! (fn [_config page-fn] (page-fn page)))
    (set! rsc/upload-resource (fn [_auth-token _resource]
                                (p/resolved {:uri "http://x/assets/by-id/abc"})))
    (set! auth/require-profile-id (fn [_token] (p/resolved (uuid/next))))
    (set! sh/write-file! (fn [_path _bytes] (p/resolved nil)))
    (set! capture/resolve-host (fn [_host] (p/resolved ["93.184.216.34"])))
    (fn []
      (set! bw/exec! orig-exec)
      (set! rsc/upload-resource orig-upload)
      (set! auth/require-profile-id orig-auth)
      (set! sh/write-file! orig-write)
      (set! capture/resolve-host orig-resolve-host))))

(t/deftest conform-params-accepts-http-and-https-urls-with-defaults
  (doseq [url ["http://example.com" "https://example.com/page"]]
    (let [params (capture/conform-params {:url url})]
      (t/is (= url (:url params)))
      (t/is (= 1280 (:viewport-width params)))
      (t/is (= 800 (:viewport-height params)))
      (t/is (false? (:full-page? params)))
      (t/is (= 0 (:delay-ms params))))))

(t/deftest conform-params-rejects-file-javascript-data-and-ftp-schemes
  (doseq [url ["file:///etc/passwd"
               "javascript:alert(1)"
               "data:text/html,<h1>x</h1>"
               "ftp://example.com/file"]]
    (let [cause (try
                  (capture/conform-params {:url url})
                  nil
                  (catch :default cause cause))]
      (t/is (some? cause) url)
      (t/is (= :validation (:type (ex-data cause))) url)
      (t/is (= :invalid-url (:code (ex-data cause))) url))))

(t/deftest conform-params-enforces-viewport-bounds
  (t/is (= 320 (:viewport-width
                (capture/conform-params {:url "https://example.com"
                                         :viewport-width 320}))))
  (t/is (= 4096 (:viewport-height
                 (capture/conform-params {:url "https://example.com"
                                          :viewport-height 4096}))))
  (doseq [params [{:viewport-width 319}
                  {:viewport-width 4097}
                  {:viewport-height 319}
                  {:viewport-height 4097}
                  {:delay-ms -1}
                  {:delay-ms 30001}]]
    (let [cause (try
                  (capture/conform-params (merge {:url "https://example.com"} params))
                  nil
                  (catch :default cause cause))]
      (t/is (some? cause) (str params))
      (t/is (= :validation (:type (ex-data cause))) (str params)))))

(t/deftest conform-params-validates-full-page-flag
  (t/is (true? (:full-page? (capture/conform-params {:url "https://example.com"
                                                     :full-page? true}))))
  (t/is (false? (:full-page? (capture/conform-params {:url "https://example.com"
                                                      :full-page? false}))))
  (let [cause (try
                (capture/conform-params {:url "https://example.com"
                                         :full-page? "yes"})
                nil
                (catch :default cause cause))]
    (t/is (some? cause))
    (t/is (= :validation (:type (ex-data cause))))))

(t/deftest conform-params-rejects-private-loopback-link-local-and-metadata-targets
  (doseq [url ["http://127.0.0.1/"
               "http://localhost/"
               "http://api.localhost/"
               "http://10.0.0.1/"
               "http://172.16.0.1/"
               "http://192.168.1.1/"
               "http://169.254.169.254/latest/meta-data"
               "http://0x7f000001/"
               "http://2130706433/"
               "http://[::1]/"
               "http://[fe80::1]/"
               "http://[fd00:ec2::254]/"
               "http://[::ffff:127.0.0.1]/"]]
    (let [cause (try
                  (capture/conform-params {:url url})
                  nil
                  (catch :default cause cause))]
      (t/is (some? cause) url)
      (t/is (= :validation (:type (ex-data cause))) url)
      (t/is (= :ssrf-blocked-target (:code (ex-data cause))) url))))

(t/deftest blocked-address-covers-private-loopback-link-local-reserved-and-transition-ranges
  (doseq [address ["127.0.0.1" "10.1.2.3" "172.16.0.1" "192.168.1.1"
                   "169.254.169.254" "100.64.0.1" "192.0.2.1" "198.18.0.1"
                   "203.0.113.1" "224.0.0.1" "255.255.255.255"
                   "::" "::1" "fe80::1" "fc00::1" "fd00:ec2::254"
                   "::ffff:127.0.0.1" "64:ff9b::1" "2002::1" "2001:0::1"]]
    (t/is (true? (capture/blocked-address? address)) address))
  (doseq [address ["8.8.8.8" "93.184.216.34" "2606:4700:4700::1111"]]
    (t/is (false? (capture/blocked-address? address)) address)))

(t/deftest validate-url-resolves-host-and-rejects-private-addresses
  (t/async done
    (let [orig     capture/resolve-host
          restore! (fn []
                     (set! capture/resolve-host orig)
                     (done))]
      (set! capture/resolve-host (fn [_host] (p/resolved ["10.0.0.8"])))
      (-> (capture/validate-url! "https://internal.example")
          (p/then (fn [_]
                    (t/is false "private DNS result must be rejected")
                    (restore!)))
          (p/catch (fn [cause]
                     (t/is (= :validation (:type (ex-data cause))))
                     (t/is (= :ssrf-blocked-target (:code (ex-data cause))))
                     (restore!)))))))

(t/deftest validate-url-allows-public-resolution-and-rejects-unresolved-host
  (t/async done
    (let [orig     capture/resolve-host
          restore! (fn []
                     (set! capture/resolve-host orig)
                     (done))]
      (set! capture/resolve-host (fn [host]
                                   (if (= host "public.example")
                                     (p/resolved ["93.184.216.34"])
                                     (p/resolved []))))
      (-> (capture/validate-url! "https://public.example/path")
          (p/then (fn [url]
                    (t/is (= "https://public.example/path" url))
                    (-> (capture/validate-url! "https://missing.example")
                        (p/then (fn [_]
                                  (t/is false "unresolved host must be rejected")
                                  (restore!)))
                        (p/catch (fn [cause]
                                   (t/is (= :ssrf-blocked-target (:code (ex-data cause))))
                                   (restore!))))))
          (p/catch (fn [cause]
                     (t/is false (str "unexpected error: " (ex-message cause)))
                     (restore!)))))))

(t/deftest capture-handler-blocks-redirect-to-private-address
  (t/async done
    (let [orig-exec         bw/exec!
          orig-resolve-host capture/resolve-host
          orig-auth         auth/require-profile-id
          orig-upload       rsc/upload-resource
          orig-write        sh/write-file!
          aborted?          (atom false)
          continued?        (atom false)
          uploaded?         (atom false)
          wrote?            (atom false)
          route-handler     (atom nil)
          page              #js {:route (fn [_ handler]
                                          (reset! route-handler handler)
                                          (p/resolved nil))
                                 :goto (fn [_ _]
                                         (p/let [route #js {:continue (fn [& _]
                                                                        (reset! continued? true)
                                                                        (p/resolved nil))
                                                            :abort (fn [& _]
                                                                     (reset! aborted? true)
                                                                     (p/resolved nil))}
                                                 request #js {:url (fn [] "http://169.254.169.254/latest/meta-data")}]
                                           (@route-handler route request)
                                           (p/rejected (js/Error. "net::ERR_FAILED"))))
                                 :screenshot (fn [& _] (p/resolved (png-bytes 1280 800)))
                                 :waitForFunction (fn [& _] (p/resolved true))}
          restore!          (fn []
                              (set! bw/exec! orig-exec)
                              (set! capture/resolve-host orig-resolve-host)
                              (set! auth/require-profile-id orig-auth)
                              (set! rsc/upload-resource orig-upload)
                              (set! sh/write-file! orig-write))]
      (set! bw/exec! (fn [_ page-fn] (page-fn page)))
      (set! capture/resolve-host (fn [_host] (p/resolved ["93.184.216.34"])))
      (set! auth/require-profile-id (fn [_token] (p/resolved (uuid/next))))
      (set! rsc/upload-resource (fn [_ _]
                                  (reset! uploaded? true)
                                  (p/resolved {:uri "http://x/assets/by-id/abc"})))
      (set! sh/write-file! (fn [_ _]
                             (reset! wrote? true)
                             (p/resolved nil)))
      (-> (capture/capture-handler {:request/auth-token "token"
                                    :request/params {:url "https://example.com/start"}})
          (p/then (fn [_]
                    (restore!)
                    (t/is false "redirect to metadata must be rejected")
                    (done)))
          (p/catch (fn [cause]
                     (restore!)
                     (t/is (= :validation (:type (ex-data cause))))
                     (t/is (= :ssrf-blocked-target (:code (ex-data cause))))
                     (t/is (true? @aborted?))
                     (t/is (false? @continued?))
                     (t/is (false? @uploaded?))
                     (t/is (false? @wrote?))
                     (done)))))))

(t/deftest capture-handler-returns-uploaded-uri-dimensions-and-mime-type
  (t/async done
    (let [restore! (install-stubs! (png-bytes 1280 800))]
      (-> (capture/capture-handler {:request/auth-token "token"
                                    :request/params {:url "https://example.com"}})
          (p/then (fn [exchange]
                    (restore!)
                    (t/is (= {:uri "http://x/assets/by-id/abc"
                              :width 1280
                              :height 800
                              :mime-type "image/png"}
                             (:response/body exchange)))
                    (done)))
          (p/catch (fn [cause]
                     (restore!)
                     (t/is false (str "unexpected error: " (ex-message cause)))
                     (done)))))))

(t/deftest capture-handler-reports-png-dimensions-from-ihdr
  (t/async done
    (let [restore! (install-stubs! (png-bytes 1280 2200))]
      (-> (capture/capture-handler {:request/auth-token "token"
                                    :request/params {:url "https://example.com"
                                                     :full-page? true}})
          (p/then (fn [exchange]
                    (restore!)
                    (t/is (= {:uri "http://x/assets/by-id/abc"
                              :width 1280
                              :height 2200
                              :mime-type "image/png"}
                             (:response/body exchange)))
                    (done)))
          (p/catch (fn [cause]
                     (restore!)
                     (t/is false (str "unexpected error: " (ex-message cause)))
                     (done)))))))

(t/deftest capture-handler-requires-authentication
  (t/async done
    (let [orig-resolve auth/resolve-profile-id
          orig-exec    bw/exec!
          touched      (atom false)]
      (set! auth/resolve-profile-id (fn [_token] (p/resolved nil)))
      (set! bw/exec! (fn [& _]
                       (reset! touched true)
                       (p/resolved nil)))
      (-> (capture/capture-handler {:request/auth-token "unknown"
                                    :request/params {:url "https://example.com"}})
          (p/then (fn [_exchange]
                    (set! auth/resolve-profile-id orig-resolve)
                    (set! bw/exec! orig-exec)
                    (t/is false "anonymous call must be rejected")
                    (done)))
          (p/catch (fn [cause]
                     (set! auth/resolve-profile-id orig-resolve)
                     (set! bw/exec! orig-exec)
                     (t/is (= :authentication (:type (ex-data cause))))
                     (t/is (= :authentication-required (:code (ex-data cause))))
                     (t/is (false? @touched))
                     (done)))))))
