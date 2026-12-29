;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns backend-tests.rpc-mcp-design-test
  (:require
   [app.rpc :as-alias rpc]
   [backend-tests.helpers :as th]
   [clojure.test :as t]))

(t/use-fixtures :once th/state-init)
(t/use-fixtures :each th/database-reset)

(defn- create-file!
  [prof]
  (let [out (th/command! {::th/type :create-file
                          ::rpc/profile-id (:id prof)
                          :project-id (:default-project-id prof)
                          :name "test-file"})]
    (t/is (nil? (:error out)))
    (:result out)))

(defn- get-file!
  [prof file-id]
  (let [out (th/command! {::th/type :get-file
                          ::rpc/profile-id (:id prof)
                          :id file-id
                          :components-v2 true})]
    (t/is (nil? (:error out)))
    (:result out)))

(defn- apply-ops!
  [prof file-id ops & {:as extra}]
  (th/command! (merge {::th/type :mcp-apply-design-ops
                       ::rpc/profile-id (:id prof)
                       :file-id file-id
                       :ops ops}
                      extra)))

(defn- add-page!
  [prof file-id name ref]
  (let [out (apply-ops! prof file-id
                        [{:op :add-page :name name :ref ref}])]
    (t/is (nil? (:error out)))
    (-> out :result :results first :id)))

(t/deftest add-page-creates-page-and-returns-ref-to-id
  (let [prof   (th/create-profile* 1 {:is-active true})
        file   (create-file! prof)
        before (get-file! prof (:id file))
        out    (apply-ops! prof (:id file)
                           [{:op :add-page :name "Second" :ref "p2"}])
        result (:result out)
        after  (get-file! prof (:id file))
        p2     (first (filter #(= "p2" (:ref %)) (:results result)))]

    (t/is (nil? (:error out)))
    (t/is (= (inc (:revn before)) (:revn result)))
    (t/is (= (inc (:revn before)) (:revn after)))
    (t/is (some? p2))
    (t/is (= "add-page" (:op p2)))
    (t/is (uuid? (:id p2)))
    (t/is (= "Second" (get-in after [:data :pages-index (:id p2) :name])))
    (t/is (contains? (set (get-in after [:data :pages])) (:id p2)))))

(t/deftest rename-page-updates-name
  (let [prof   (th/create-profile* 1 {:is-active true})
        file   (create-file! prof)
        before (get-file! prof (:id file))
        page-id (first (get-in before [:data :pages]))
        out    (apply-ops! prof (:id file)
                           [{:op :rename-page
                             :page-id (str page-id)
                             :name "Renamed"}])
        after  (get-file! prof (:id file))]

    (t/is (nil? (:error out)))
    (t/is (= "Renamed" (get-in after [:data :pages-index page-id :name])))))

(t/deftest reorder-page-moves-index
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        before  (get-file! prof (:id file))
        first-id (first (get-in before [:data :pages]))
        second-id (add-page! prof (:id file) "Second" "p2")
        reordered (get-in (get-file! prof (:id file)) [:data :pages])
        out     (apply-ops! prof (:id file)
                            [{:op :reorder-page :page-id first-id :index 1}])
        after   (get-file! prof (:id file))
        pages   (get-in after [:data :pages])]

    (t/is (nil? (:error out)))
    (t/is (= [first-id second-id] reordered))
    (t/is (= [second-id first-id] pages))))

(t/deftest delete-page-removes-page
  (let [prof      (th/create-profile* 1 {:is-active true})
        file      (create-file! prof)
        before    (get-file! prof (:id file))
        first-id  (first (get-in before [:data :pages]))
        second-id (add-page! prof (:id file) "Second" "p2")
        out       (apply-ops! prof (:id file)
                              [{:op :delete-page :page-id second-id}])
        after     (get-file! prof (:id file))]

    (t/is (nil? (:error out)))
    (t/is (= [first-id] (get-in after [:data :pages])))
    (t/is (not (contains? (get-in after [:data :pages-index]) second-id)))))

(t/deftest unknown-op-is-validation-error
  (let [prof   (th/create-profile* 1 {:is-active true})
        file   (create-file! prof)
        before (get-file! prof (:id file))
        out    (apply-ops! prof (:id file) [{:op :nope}])
        after  (get-file! prof (:id file))
        error  (:error out)]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (= (:revn before) (:revn after)))))

(t/deftest missing-ref-target-fails-whole-batch
  (let [prof   (th/create-profile* 1 {:is-active true})
        file   (create-file! prof)
        before (get-file! prof (:id file))
        out    (apply-ops! prof (:id file)
                           [{:op :add-page :name "Second" :ref "p2"}
                            {:op :rename-page :page-id "missing" :name "X"}])
        after  (get-file! prof (:id file))
        error  (:error out)]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (= (:revn before) (:revn after)))
    (t/is (= (get-in before [:data :pages]) (get-in after [:data :pages])))))

(t/deftest stale-expected-revn-rejected
  (let [prof   (th/create-profile* 1 {:is-active true})
        file   (create-file! prof)
        before (get-file! prof (:id file))
        out    (apply-ops! prof (:id file)
                           [{:op :add-page :name "Second" :ref "p2"}]
                           :expected-revn 99)
        after  (get-file! prof (:id file))
        error  (:error out)]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (th/ex-of-code? error :revn-conflict))
    (t/is (= (:revn before) (:revn after)))
    (t/is (= (get-in before [:data :pages]) (get-in after [:data :pages])))))

(t/deftest empty-ops-is-validation-error
  (let [prof   (th/create-profile* 1 {:is-active true})
        file   (create-file! prof)
        before (get-file! prof (:id file))
        out    (apply-ops! prof (:id file) [])
        after  (get-file! prof (:id file))
        error  (:error out)]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (= (:revn before) (:revn after)))
    (t/is (= (get-in before [:data :pages]) (get-in after [:data :pages])))))
