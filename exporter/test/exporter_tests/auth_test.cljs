;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns exporter-tests.auth-test
  (:require
   [app.auth :as auth]
   [cljs.test :as t :include-macros true]))

(t/deftest auth-headers-uses-token-header-for-access-tokens
  (t/is (= {"Authorization" "Token tok"}
           (js->clj (auth/auth-headers "tok" :token)))))

(t/deftest auth-headers-keeps-bearer-for-session-tokens
  (let [headers (auth/auth-headers "tok" :session)]
    (t/is (= "Bearer tok" (aget headers "Authorization")))))

(t/deftest asset-headers-uses-authorization-token-for-access-tokens
  (let [headers (auth/asset-headers "tok" :token)]
    (t/is (= "Token tok" (aget headers "Authorization")))
    (t/is (nil? (aget headers "Cookie")))))

(t/deftest asset-headers-uses-cookie-for-session-tokens
  (let [headers (auth/asset-headers "tok" :session)]
    (t/is (= "auth-token=tok" (aget headers "Cookie")))
    (t/is (nil? (aget headers "Authorization")))))
