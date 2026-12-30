;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns backend-tests.mcp-design-ops-test
  (:require
   [app.common.files.changes-builder :as cb]
   [app.common.files.helpers :as cfh]
   [app.common.geom.shapes :as gsh]
   [app.common.types.components-list :as ctkl]
   [app.common.types.shape :as cts]
   [app.common.types.shape.layout :as ctl]
   [app.common.types.tokens-lib :as ctob]
   [app.common.uuid :as uuid]
   [app.db :as db]
   [app.mcp.svg :as mcp.svg]
   [app.rpc :as-alias rpc]
   [app.rpc.commands.files-update :as files-update]
   [app.storage :as sto]
   [backend-tests.helpers :as th]
   [backend-tests.storage-test :as stt]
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

(defn- add-page-changes
  [page-id name]
  (-> (cb/empty-changes)
      (cb/add-empty-page page-id name)
      :redo-changes))

(defn- apply-ops!
  [prof file-id ops]
  (th/command! {::th/type :mcp-apply-design-ops
                ::rpc/profile-id (:id prof)
                :file-id file-id
                :ops ops}))

(defn- get-token-defs
  [prof file-id]
  (let [out (th/command! {::th/type :mcp-get-token-defs
                          ::rpc/profile-id (:id prof)
                          :file-id file-id})]
    (t/is (nil? (:error out)))
    (:result out)))

(defn- page-id
  [file]
  (first (get-in file [:data :pages])))

(defn- page-objects
  [file page-id]
  (get-in file [:data :pages-index page-id :objects]))

(defn- result-by-ref
  [out ref]
  (first (filter #(= ref (:ref %)) (get-in out [:result :results]))))

(defn- text-node-values
  [content]
  (->> (tree-seq map? :children content)
       (keep :text)))

(defn- close-to?
  [actual expected]
  (< (Math/abs (double (- actual expected))) 0.001))

(t/deftest apply-changes-increments-revn
  (let [prof      (th/create-profile* 1 {:is-active true})
        file      (create-file! prof)
        before    (get-file! prof (:id file))
        old-revn  (:revn before)
        page-id   (uuid/next)
        changes   (add-page-changes page-id "Second")
        result    (db/tx-run! th/*system*
                              (fn [cfg]
                                (files-update/apply-changes!
                                 cfg {:id (:id file)
                                      :profile-id (:id prof)
                                      :changes changes})))
        after     (get-file! prof (:id file))]

    (t/is (= (inc old-revn) (:revn result)))
    (t/is (= (inc old-revn) (:revn after)))
    (t/is (contains? (set (get-in after [:data :pages])) page-id))
    (t/is (= "Second" (get-in after [:data :pages-index page-id :name])))))

(t/deftest apply-changes-rejects-stale-expected-revn
  (let [prof      (th/create-profile* 1 {:is-active true})
        file      (create-file! prof)
        _         (db/tx-run! th/*system*
                              (fn [cfg]
                                (files-update/apply-changes!
                                 cfg {:id (:id file)
                                      :profile-id (:id prof)
                                      :changes (add-page-changes (uuid/next) "Second")})))
        before    (get-file! prof (:id file))
        error     (try
                    (db/tx-run! th/*system*
                                (fn [cfg]
                                  (files-update/apply-changes!
                                   cfg {:id (:id file)
                                        :profile-id (:id prof)
                                        :expected-revn 0
                                        :changes (add-page-changes (uuid/next) "Third")})))
                    nil
                    (catch Exception e e))
        after     (get-file! prof (:id file))]

    (t/is (= 1 (:revn before)))
    (t/is (some? error))
    (t/is (= :revn-conflict (:code (ex-data error))))
    (t/is (= (:revn before) (:revn after)))
    (t/is (= 2 (count (get-in after [:data :pages]))))))

(t/deftest apply-changes-rejects-other-profile
  (let [owner     (th/create-profile* 1 {:is-active true})
        other     (th/create-profile* 2 {:is-active true})
        file      (create-file! owner)
        before    (get-file! owner (:id file))
        error     (try
                    (db/tx-run! th/*system*
                                (fn [cfg]
                                  (files-update/apply-changes!
                                   cfg {:id (:id file)
                                        :profile-id (:id other)
                                        :changes (add-page-changes (uuid/next) "Second")})))
                    nil
                    (catch Exception e e))
        after     (get-file! owner (:id file))]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :not-found))
    (t/is (= (:revn before) (:revn after)))
    (t/is (= 1 (count (get-in after [:data :pages]))))))

(t/deftest add-board-then-rectangle-inside-it-in-one-batch
  (let [prof     (th/create-profile* 1 {:is-active true})
        file     (create-file! prof)
        file-id  (:id file)
        before   (get-file! prof file-id)
        pid      (page-id before)
        out      (apply-ops!
                  prof file-id
                  [{:op :add-board :page-id pid :ref "card"
                    :x 0 :y 0 :width 300 :height 200 :name "Card"}
                   {:op :add-rectangle :page-id pid :parent-id "card"
                    :ref "box" :x 10 :y 20 :width 100 :height 50
                    :fills [{:fill-color "#FF0000" :fill-opacity 1}]}])
        after    (get-file! prof file-id)
        objects  (page-objects after pid)
        card-id  (-> (result-by-ref out "card") :id)
        box-id   (-> (result-by-ref out "box") :id)
        card     (get objects card-id)
        box      (get objects box-id)
        selrect  (:selrect box)
        fill     (first (:fills box))]

    (t/is (nil? (:error out)))
    (t/is (= :frame (:type card)))
    (t/is (some #{box-id} (:shapes card)))
    (t/is (= card-id (:parent-id box)))
    (t/is (= card-id (:frame-id box)))
    (t/is (== 10 (:x selrect)))
    (t/is (== 20 (:y selrect)))
    (t/is (== 100 (:width selrect)))
    (t/is (== 50 (:height selrect)))
    (t/is (= "#FF0000" (:fill-color fill)))
    (t/is (== 1 (:fill-opacity fill)))))

(t/deftest add-ellipse-and-path
  (let [prof     (th/create-profile* 1 {:is-active true})
        file     (create-file! prof)
        file-id  (:id file)
        before   (get-file! prof file-id)
        pid      (page-id before)
        out      (apply-ops!
                  prof file-id
                  [{:op :add-ellipse :page-id pid :ref "ell"
                    :x 0 :y 0 :width 40 :height 30}
                   {:op :add-path :page-id pid :ref "line"
                    :x 5 :y 6 :width 20 :height 10}])
        after    (get-file! prof file-id)
        objects  (page-objects after pid)
        ell-id   (-> (result-by-ref out "ell") :id)
        line-id  (-> (result-by-ref out "line") :id)
        ell      (get objects ell-id)
        path     (get objects line-id)
        selrect  (:selrect path)]

    (t/is (nil? (:error out)))
    (t/is (= :circle (:type ell)))
    (t/is (= :path (:type path)))
    (t/is (some? (:content path)))
    (t/is (some? selrect))
    (t/is (== 5 (:x selrect)))
    (t/is (== 6 (:y selrect)))
    (t/is (== 20 (:width selrect)))
    (t/is (== 10 (:height selrect)))))

(t/deftest add-text-sets-content-and-bounds
  (let [prof     (th/create-profile* 1 {:is-active true})
        file     (create-file! prof)
        file-id  (:id file)
        before   (get-file! prof file-id)
        pid      (page-id before)
        out      (apply-ops!
                  prof file-id
                  [{:op :add-text :page-id pid :ref "title"
                    :x 10 :y 20 :width 200 :height 40
                    :text "Hello world" :font-size 24}])
        after    (get-file! prof file-id)
        objects  (page-objects after pid)
        title-id (-> (result-by-ref out "title") :id)
        shape    (get objects title-id)
        selrect  (:selrect shape)
        nodes    (->> (tree-seq map? :children (:content shape))
                      (filter #(contains? % :text)))
        fill     (first (:fills (first nodes)))]

    (t/is (nil? (:error out)))
    (t/is (= :text (:type shape)))
    (t/is (= :fixed (:grow-type shape)))
    (t/is (== 10 (:x selrect)))
    (t/is (== 20 (:y selrect)))
    (t/is (== 200 (:width selrect)))
    (t/is (== 40 (:height selrect)))
    (t/is (some #(= "Hello world" %) (text-node-values (:content shape))))
    (t/is (seq (:fills (first nodes))))
    (t/is (string? (:fill-color fill)))
    (t/is (== 1 (:fill-opacity fill)))))

(t/deftest add-text-honors-horizontal-and-vertical-alignment
  (let [prof     (th/create-profile* 1 {:is-active true})
        file     (create-file! prof)
        file-id  (:id file)
        before   (get-file! prof file-id)
        pid      (page-id before)
        out      (apply-ops!
                  prof file-id
                  [{:op :add-text :page-id pid :ref "label"
                    :x 100 :y 50 :width 200 :height 48
                    :text "Book a demo" :font-size 14 :font-weight 600
                    :align "center" :vertical-align "center"}])
        after    (get-file! prof file-id)
        objects  (page-objects after pid)
        shape    (get objects (-> (result-by-ref out "label") :id))
        line     (first (:position-data shape))
        root     (:content shape)]
    (t/is (nil? (:error out)))
    (t/is (= "center" (:vertical-align root)))
    (t/is (= "center" (get-in root [:children 0 :children 0 :text-align])))
    (t/is (some? line))
    (t/is (close-to? (:y line) 82.4))
    (t/is (close-to? (+ (:x line) (/ (:width line) 2.0)) 200.0))))

(t/deftest add-shape-without-page-id-is-validation-error
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-rectangle :x 0 :y 0 :width 10 :height 10}])
        after   (get-file! prof file-id)
        error   (:error out)]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (= (:revn before) (:revn after)))))

(t/deftest add-shape-with-unknown-page-id-is-validation-error
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-rectangle :page-id (uuid/next)
                   :x 0 :y 0 :width 10 :height 10}])
        after   (get-file! prof file-id)
        error   (:error out)]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (= (:revn before) (:revn after)))))

(t/deftest add-shapes-on-two-pages-in-one-batch-keeps-pages-isolated
  (let [prof      (th/create-profile* 1 {:is-active true})
        file      (create-file! prof)
        file-id   (:id file)
        before    (get-file! prof file-id)
        pid       (page-id before)
        out       (apply-ops!
                   prof file-id
                   [{:op :add-page :name "Second" :ref "p2"}
                    {:op :add-board :page-id pid :ref "card-a"
                     :x 0 :y 0 :width 100 :height 100}
                    {:op :add-rectangle :page-id "p2" :ref "box-b"
                     :x 5 :y 5 :width 20 :height 20}
                    {:op :add-ellipse :page-id pid :ref "ell-a"
                     :x 10 :y 10 :width 30 :height 30}])
        after     (get-file! prof file-id)
        p2-id     (-> (result-by-ref out "p2") :id)
        card-a-id (-> (result-by-ref out "card-a") :id)
        box-b-id  (-> (result-by-ref out "box-b") :id)
        ell-a-id  (-> (result-by-ref out "ell-a") :id)
        objs-a    (page-objects after pid)
        objs-b    (page-objects after p2-id)
        box-b     (get objs-b box-b-id)]

    (t/is (nil? (:error out)))
    (t/is (contains? objs-a card-a-id))
    (t/is (contains? objs-a ell-a-id))
    (t/is (not (contains? objs-a box-b-id)))
    (t/is (contains? objs-b box-b-id))
    (t/is (not (contains? objs-b card-a-id)))
    (t/is (not (contains? objs-b ell-a-id)))
    (t/is (= uuid/zero (:parent-id box-b)))
    (t/is (= uuid/zero (:frame-id box-b)))))

(t/deftest cross-page-parent-id-fails-whole-batch
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-page :name "Second" :ref "p2"}
                  {:op :add-board :page-id pid :ref "card-a"
                   :x 0 :y 0 :width 100 :height 100}
                  {:op :add-rectangle :page-id "p2" :parent-id "card-a"
                   :x 5 :y 5 :width 20 :height 20}])
        after   (get-file! prof file-id)
        error   (:error out)]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (= (:revn before) (:revn after)))
    (t/is (= (get-in before [:data :pages])
             (get-in after [:data :pages])))))

(t/deftest malformed-shape-ops-are-validation-errors
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)]
    (doseq [op [{:op :add-rectangle :page-id pid}
                {:op :add-path :page-id pid :content "x"}]]
      (let [out   (apply-ops! prof file-id [op])
            after (get-file! prof file-id)
            error (:error out)]
        (t/is (some? error))
        (t/is (th/ex-of-type? error :validation))
        (t/is (= (:revn before) (:revn after)))))))

(t/deftest update-shape-styles
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-rectangle :page-id pid :ref "box"
                   :x 0 :y 0 :width 100 :height 50}
                  {:op :update-shape :page-id pid :shape-id "box"
                   :attrs {:fills [{:fill-color "#00FF00" :fill-opacity 1}]
                           :name "Renamed"
                           :opacity 0.5}}])
        after   (get-file! prof file-id)
        box-id  (-> (result-by-ref out "box") :id)
        shape   (get (page-objects after pid) box-id)]

    (t/is (nil? (:error out)))
    (t/is (= "Renamed" (:name shape)))
    (t/is (== 0.5 (:opacity shape)))
    (t/is (= "#00FF00" (-> shape :fills first :fill-color)))))

(t/deftest update-shape-geometry-resizes
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-rectangle :page-id pid :ref "box"
                   :x 10 :y 20 :width 100 :height 50}
                  {:op :update-shape :page-id pid :shape-id "box"
                   :attrs {:width 250}}])
        after   (get-file! prof file-id)
        box-id  (-> (result-by-ref out "box") :id)
        shape   (get (page-objects after pid) box-id)
        selrect (:selrect shape)]

    (t/is (nil? (:error out)))
    (t/is (== 250 (:width selrect)))
    (t/is (== 10 (:x selrect)))
    (t/is (== 20 (:y selrect)))))

(t/deftest update-shape-geometry-rotation-alone
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-rectangle :page-id pid :ref "box"
                   :x 0 :y 0 :width 100 :height 50}
                  {:op :update-shape :page-id pid :shape-id "box"
                   :attrs {:rotation 90}}])
        after   (get-file! prof file-id)
        box-id  (-> (result-by-ref out "box") :id)
        shape   (get (page-objects after pid) box-id)
        bounds  (gsh/bounding-box shape)]

    (t/is (nil? (:error out)))
    (t/is (close-to? (:rotation shape) 90))
    (t/is (close-to? (:width bounds) 50))
    (t/is (close-to? (:height bounds) 100))
    (t/is (close-to? (:x bounds) 25))
    (t/is (close-to? (:y bounds) -25))))

(t/deftest update-shape-geometry-rotation-with-position
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-rectangle :page-id pid :ref "box"
                   :x 0 :y 0 :width 100 :height 50}
                  {:op :update-shape :page-id pid :shape-id "box"
                   :attrs {:rotation 90 :x 100}}])
        after   (get-file! prof file-id)
        box-id  (-> (result-by-ref out "box") :id)
        shape   (get (page-objects after pid) box-id)
        bounds  (gsh/bounding-box shape)]

    (t/is (nil? (:error out)))
    (t/is (close-to? (:rotation shape) 90))
    (t/is (close-to? (:x bounds) 100))
    (t/is (close-to? (:y bounds) -25))
    (t/is (close-to? (:width bounds) 50))
    (t/is (close-to? (:height bounds) 100))))

(t/deftest update-shape-geometry-resize-with-rotation
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-rectangle :page-id pid :ref "box"
                   :x 0 :y 0 :width 100 :height 50}
                  {:op :update-shape :page-id pid :shape-id "box"
                   :attrs {:width 200 :rotation 90}}])
        after   (get-file! prof file-id)
        box-id  (-> (result-by-ref out "box") :id)
        shape   (get (page-objects after pid) box-id)
        bounds  (gsh/bounding-box shape)]

    (t/is (nil? (:error out)))
    (t/is (close-to? (:rotation shape) 90))
    (t/is (close-to? (:width bounds) 50))
    (t/is (close-to? (:height bounds) 200))
    (t/is (close-to? (:x bounds) 75))
    (t/is (close-to? (:y bounds) -75))))

(t/deftest update-shape-without-page-id-locates-shape
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-rectangle :page-id pid :ref "box"
                   :x 0 :y 0 :width 100 :height 50}
                  {:op :update-shape :shape-id "box"
                   :attrs {:name "Found" :opacity 0.25}}])
        after   (get-file! prof file-id)
        box-id  (-> (result-by-ref out "box") :id)
        shape   (get (page-objects after pid) box-id)]

    (t/is (nil? (:error out)))
    (t/is (= "Found" (:name shape)))
    (t/is (== 0.25 (:opacity shape)))))

(t/deftest update-shape-unknown-shape-without-page-id-is-validation-error
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        out     (apply-ops!
                 prof file-id
                 [{:op :update-shape :shape-id (uuid/next)
                   :attrs {:opacity 0.5}}])
        after   (get-file! prof file-id)
        error   (:error out)]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (th/ex-of-code? error :invalid-op))
    (t/is (= (:revn before) (:revn after)))))

(t/deftest update-shape-rejects-text-attrs-on-non-text-shape
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        add-out (apply-ops!
                 prof file-id
                 [{:op :add-rectangle :page-id pid :ref "box"
                   :x 0 :y 0 :width 100 :height 50}])
        box-id  (-> (result-by-ref add-out "box") :id)
        mid     (get-file! prof file-id)]
    (doseq [attrs [{:characters "Hello"} {:font-size 20}]]
      (let [out   (apply-ops!
                   prof file-id
                   [{:op :update-shape :page-id pid :shape-id box-id
                     :attrs attrs}])
            after (get-file! prof file-id)
            error (:error out)]
        (t/is (some? error))
        (t/is (th/ex-of-type? error :validation))
        (t/is (th/ex-of-code? error :invalid-op))
        (t/is (= (:revn mid) (:revn after)))
        (t/is (= (page-objects mid pid) (page-objects after pid)))))))

(t/deftest update-text-characters
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-text :page-id pid :ref "title"
                   :x 0 :y 0 :width 200 :height 40 :text "Old"}
                  {:op :update-shape :page-id pid :shape-id "title"
                   :attrs {:characters "Hello"}}])
        after   (get-file! prof file-id)
        title-id (-> (result-by-ref out "title") :id)
        shape   (get (page-objects after pid) title-id)]

    (t/is (nil? (:error out)))
    (t/is (some #(= "Hello" %) (text-node-values (:content shape))))))

(t/deftest update-shape-rejects-unknown-attr
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        add-out (apply-ops!
                 prof file-id
                 [{:op :add-rectangle :page-id pid :ref "box"
                   :x 0 :y 0 :width 100 :height 50}])
        box-id  (-> (result-by-ref add-out "box") :id)
        mid     (get-file! prof file-id)
        out     (apply-ops!
                 prof file-id
                 [{:op :update-shape :page-id pid :shape-id box-id
                   :attrs {:not-an-attr 1}}])
        after   (get-file! prof file-id)
        error   (:error out)]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (= (:revn mid) (:revn after)))
    (t/is (= (page-objects mid pid) (page-objects after pid)))))

(t/deftest delete-shape-removes-it
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        add-out (apply-ops!
                 prof file-id
                 [{:op :add-rectangle :page-id pid :ref "box"
                   :x 0 :y 0 :width 100 :height 50}])
        box-id  (-> (result-by-ref add-out "box") :id)
        out     (apply-ops!
                 prof file-id
                 [{:op :delete-shape :page-id pid :shape-id box-id}])
        after   (get-file! prof file-id)
        objects (page-objects after pid)]

    (t/is (nil? (:error out)))
    (t/is (not (contains? objects box-id)))
    (t/is (not (some #{box-id}
                     (get-in objects [uuid/zero :shapes]))))))

(t/deftest delete-shape-resizes-ancestor-group
  (let [prof      (th/create-profile* 1 {:is-active true})
        file      (create-file! prof)
        file-id   (:id file)
        before    (get-file! prof file-id)
        pid       (page-id before)
        add-out   (apply-ops!
                   prof file-id
                   [{:op :add-rectangle :page-id pid :ref "a"
                     :x 0 :y 0 :width 10 :height 10}
                    {:op :add-rectangle :page-id pid :ref "b"
                     :x 100 :y 100 :width 10 :height 10}])
        a-id      (-> (result-by-ref add-out "a") :id)
        b-id      (-> (result-by-ref add-out "b") :id)
        group-id  (uuid/next)
        grouped   (get-file! prof file-id)
        page      (get-in grouped [:data :pages-index pid])
        objects   (:objects page)
        group     (cts/setup-shape {:id group-id :type :group :name "Group"
                                    :x 0 :y 0 :width 110 :height 110
                                    :parent-id uuid/zero :frame-id uuid/zero
                                    :shapes []})
        changes   (-> (cb/empty-changes nil pid)
                      (cb/with-page page)
                      (cb/with-objects objects)
                      (cb/add-object group)
                      (cb/change-parent group-id [(get objects a-id) (get objects b-id)])
                      (cb/resize-parents [group-id])
                      :redo-changes)
        _         (db/tx-run! th/*system*
                              (fn [cfg]
                                (files-update/apply-changes!
                                 cfg {:id file-id
                                      :profile-id (:id prof)
                                      :changes changes})))
        mid       (get-file! prof file-id)
        group-mid (get (page-objects mid pid) group-id)
        out       (apply-ops!
                   prof file-id
                   [{:op :delete-shape :page-id pid :shape-id b-id}])
        after     (get-file! prof file-id)
        group-end (get (page-objects after pid) group-id)
        selrect   (:selrect group-end)]

    (t/is (nil? (:error out)))
    (t/is (close-to? (:width (:selrect group-mid)) 110))
    (t/is (close-to? (:width selrect) 10))
    (t/is (close-to? (:height selrect) 10))
    (t/is (close-to? (:x selrect) 0))
    (t/is (close-to? (:y selrect) 0))))

(t/deftest reparent-moves-shape-under-new-parent
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-board :page-id pid :ref "card"
                   :x 0 :y 0 :width 300 :height 200}
                  {:op :add-rectangle :page-id pid :ref "box"
                   :x 10 :y 20 :width 100 :height 50}
                  {:op :reparent-shape :page-id pid
                   :shape-id "box" :parent-id "card"}])
        after   (get-file! prof file-id)
        objects (page-objects after pid)
        card-id (-> (result-by-ref out "card") :id)
        box-id  (-> (result-by-ref out "box") :id)
        card    (get objects card-id)
        box     (get objects box-id)]

    (t/is (nil? (:error out)))
    (t/is (= card-id (:parent-id box)))
    (t/is (some #{box-id} (:shapes card)))))

(t/deftest reorder-shape-changes-child-order
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-board :page-id pid :ref "card"
                   :x 0 :y 0 :width 300 :height 200}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "box-a"
                   :x 10 :y 20 :width 50 :height 50}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "box-b"
                   :x 70 :y 20 :width 50 :height 50}
                  {:op :reorder-shape :page-id pid :shape-id "box-b" :index 0}])
        after    (get-file! prof file-id)
        objects  (page-objects after pid)
        card-id  (-> (result-by-ref out "card") :id)
        box-a-id (-> (result-by-ref out "box-a") :id)
        box-b-id (-> (result-by-ref out "box-b") :id)
        card     (get objects card-id)]

    (t/is (nil? (:error out)))
    (t/is (= [box-b-id box-a-id] (:shapes card)))))

(t/deftest update-text-characters-then-style-in-one-batch
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-text :page-id pid :ref "title"
                   :x 0 :y 0 :width 200 :height 40 :text "Old"}
                  {:op :update-shape :page-id pid :shape-id "title"
                   :attrs {:characters "Hello"}}
                  {:op :update-shape :page-id pid :shape-id "title"
                   :attrs {:font-size 20}}])
        after     (get-file! prof file-id)
        title-id  (-> (result-by-ref out "title") :id)
        shape     (get (page-objects after pid) title-id)
        text-node (->> (tree-seq map? :children (:content shape))
                       (filter #(contains? % :text))
                       (filter #(= "Hello" (:text %)))
                       first)]

    (t/is (nil? (:error out)))
    (t/is (some? text-node))
    (t/is (= "20" (:font-size text-node)))))

(t/deftest update-text-fills-changes-content-fill
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-text :page-id pid :ref "title"
                   :x 0 :y 0 :width 200 :height 40 :text "Old"}
                  {:op :update-shape :page-id pid :shape-id "title"
                   :attrs {:fills [{:fill-color "#0000FF" :fill-opacity 1}]}}])
        after     (get-file! prof file-id)
        title-id  (-> (result-by-ref out "title") :id)
        shape     (get (page-objects after pid) title-id)
        text-node (->> (tree-seq map? :children (:content shape))
                       (filter #(contains? % :text))
                       first)
        fill      (first (:fills text-node))]

    (t/is (nil? (:error out)))
    (t/is (= "#0000FF" (:fill-color fill)))
    (t/is (nil? (:fills shape)))))

(t/deftest set-layout-flex-configures-board
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-board :page-id pid :ref "card"
                   :x 0 :y 0 :width 300 :height 200}
                  {:op :set-layout :page-id pid :shape-id "card"
                   :layout "flex"
                   :attrs {:dir "row"
                           :row-gap 10
                           :column-gap 10
                           :horizontal-sizing "auto"
                           :vertical-sizing "auto"}}])
        after   (get-file! prof file-id)
        card-id (-> (result-by-ref out "card") :id)
        card    (get (page-objects after pid) card-id)]

    (t/is (nil? (:error out)))
    (t/is (ctl/flex-layout? card))
    (t/is (= :flex (:layout card)))
    (t/is (= :row (:layout-flex-dir card)))
    (t/is (= {:row-gap 10 :column-gap 10} (:layout-gap card)))
    (t/is (= :auto (:layout-item-h-sizing card)))
    (t/is (= :auto (:layout-item-v-sizing card)))))

(t/deftest set-layout-grid-configures-rows-columns
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-board :page-id pid :ref "card"
                   :x 0 :y 0 :width 300 :height 200}
                  {:op :set-layout :page-id pid :shape-id "card"
                   :layout "grid"
                   :attrs {:rows [{:type "fixed" :value 100}
                                  {:type "flex" :value 1}]
                           :columns [{:type "percent" :value 50}]}}])
        after   (get-file! prof file-id)
        card-id (-> (result-by-ref out "card") :id)
        card    (get (page-objects after pid) card-id)]

    (t/is (nil? (:error out)))
    (t/is (ctl/grid-layout? card))
    (t/is (= :grid (:layout card)))
    (t/is (= [{:type :fixed :value 100} {:type :flex :value 1}]
             (:layout-grid-rows card)))
    (t/is (= [{:type :percent :value 50}]
             (:layout-grid-columns card)))))

(t/deftest set-child-layout-updates-child-attrs
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-board :page-id pid :ref "card"
                   :x 0 :y 0 :width 300 :height 200}
                  {:op :set-layout :page-id pid :shape-id "card" :layout "flex"}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "box"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :set-child-layout :page-id pid :shape-id "box"
                   :attrs {:horizontal-sizing "fill"
                           :top-margin 4
                           :right-margin 8
                           :bottom-margin 4
                           :left-margin 8}}])
        after   (get-file! prof file-id)
        box-id  (-> (result-by-ref out "box") :id)
        box     (get (page-objects after pid) box-id)]

    (t/is (nil? (:error out)))
    (t/is (= :fill (:layout-item-h-sizing box)))
    (t/is (= {:m1 4 :m2 8 :m3 4 :m4 8} (:layout-item-margin box)))
    (t/is (= :simple (:layout-item-margin-type box)))))

(t/deftest set-grid-cell-sets-cell
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-board :page-id pid :ref "card"
                   :x 0 :y 0 :width 300 :height 200}
                  {:op :set-layout :page-id pid :shape-id "card"
                   :layout "grid"
                   :attrs {:rows [{:type :fixed :value 100}
                                  {:type :fixed :value 100}]
                           :columns [{:type :fixed :value 100}
                                     {:type :fixed :value 100}]}}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "box"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :set-grid-cell :page-id pid :shape-id "box"
                   :row 1 :column 2 :row-span 2 :column-span 1}])
        after     (get-file! prof file-id)
        card-id   (-> (result-by-ref out "card") :id)
        box-id    (-> (result-by-ref out "box") :id)
        card      (get (page-objects after pid) card-id)
        cell      (ctl/get-cell-by-shape-id card box-id)]

    (t/is (nil? (:error out)))
    (t/is (some? cell))
    (t/is (= 1 (:row cell)))
    (t/is (= 2 (:column cell)))
    (t/is (= 2 (:row-span cell)))
    (t/is (= 1 (:column-span cell)))
    (t/is (= [box-id] (:shapes cell)))
    (t/is (= :manual (:position cell)))
    (t/is (some #{box-id} (mapcat :shapes (vals (:layout-grid-cells card)))))))

(t/deftest set-grid-cell-relocates-occupant-of-target-cell
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-board :page-id pid :ref "card"
                   :x 0 :y 0 :width 300 :height 200}
                  {:op :set-layout :page-id pid :shape-id "card"
                   :layout "grid"
                   :attrs {:rows [{:type :fixed :value 100}]
                           :columns [{:type :fixed :value 100}
                                     {:type :fixed :value 100}]}}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "a"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "b"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :set-grid-cell :page-id pid :shape-id "a"
                   :row 1 :column 1}
                  {:op :set-grid-cell :page-id pid :shape-id "b"
                   :row 1 :column 2}
                  {:op :set-grid-cell :page-id pid :shape-id "b"
                   :row 1 :column 1}])
        after     (get-file! prof file-id)
        card-id   (-> (result-by-ref out "card") :id)
        a-id      (-> (result-by-ref out "a") :id)
        b-id      (-> (result-by-ref out "b") :id)
        card      (get (page-objects after pid) card-id)
        cell-1-1  (ctl/get-cell-by-position card 1 1)
        cell-1-2  (ctl/get-cell-by-position card 1 2)]

    (t/is (nil? (:error out)))
    (t/is (= [b-id] (:shapes cell-1-1)))
    (t/is (= [a-id] (:shapes cell-1-2)))
    (t/is (some #{a-id} (mapcat :shapes (vals (:layout-grid-cells card)))))
    (t/is (some #{b-id} (mapcat :shapes (vals (:layout-grid-cells card)))))))

(t/deftest remove-layout-clears-layout-keys
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-board :page-id pid :ref "card"
                   :x 0 :y 0 :width 300 :height 200}
                  {:op :set-layout :page-id pid :shape-id "card" :layout "grid"
                   :attrs {:rows [{:type :fixed :value 100}]
                           :columns [{:type :fixed :value 100}]}}
                  {:op :remove-layout :page-id pid :shape-id "card"}])
        after   (get-file! prof file-id)
        card-id (-> (result-by-ref out "card") :id)
        card    (get (page-objects after pid) card-id)]

    (t/is (nil? (:error out)))
    (t/is (not (ctl/any-layout? card)))
    (t/is (not-any? #(contains? card %) ctl/layout-attrs))
    (t/is (not (contains? card :layout-grid-cells)))))

(t/deftest set-layout-unknown-attr-is-validation-error
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        add-out (apply-ops!
                 prof file-id
                 [{:op :add-board :page-id pid :ref "card"
                   :x 0 :y 0 :width 300 :height 200}])
        card-id (-> (result-by-ref add-out "card") :id)
        mid     (get-file! prof file-id)
        out     (apply-ops!
                 prof file-id
                 [{:op :set-layout :page-id pid :shape-id card-id
                   :layout "flex" :attrs {:not-a-layout-attr 1}}])
        after   (get-file! prof file-id)
        error   (:error out)]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (th/ex-of-code? error :invalid-op))
    (t/is (= (:revn mid) (:revn after)))
    (t/is (= (page-objects mid pid) (page-objects after pid)))))

(t/deftest set-layout-on-missing-shape-is-validation-error
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        out     (apply-ops!
                 prof file-id
                 [{:op :set-layout :shape-id (uuid/next)
                   :layout "flex"}])
        after   (get-file! prof file-id)
        error   (:error out)]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (th/ex-of-code? error :invalid-op))
    (t/is (= (:revn before) (:revn after)))))

(t/deftest set-layout-on-non-board-is-validation-error
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        add-out (apply-ops!
                 prof file-id
                 [{:op :add-rectangle :page-id pid :ref "box"
                   :x 0 :y 0 :width 100 :height 50}])
        box-id  (-> (result-by-ref add-out "box") :id)
        mid     (get-file! prof file-id)
        out     (apply-ops!
                 prof file-id
                 [{:op :set-layout :page-id pid :shape-id box-id
                   :layout "flex"}])
        after   (get-file! prof file-id)
        error   (:error out)]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (th/ex-of-code? error :invalid-op))
    (t/is (= (:revn mid) (:revn after)))))

(t/deftest flex-row-reflects-gap-and-sizing
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-board :page-id pid :ref "card"
                   :x 0 :y 0 :width 300 :height 200}
                  {:op :set-layout :page-id pid :shape-id "card"
                   :layout "flex"
                   :attrs {:dir "row"
                           :row-gap 10
                           :column-gap 10
                           :horizontal-sizing "auto"
                           :vertical-sizing "auto"}}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "a"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "b"
                   :x 0 :y 0 :width 50 :height 50}])
        after   (get-file! prof file-id)
        objects (page-objects after pid)
        card-id (-> (result-by-ref out "card") :id)
        a-id    (-> (result-by-ref out "a") :id)
        b-id    (-> (result-by-ref out "b") :id)
        card-bb (gsh/bounding-box (get objects card-id))
        a-bb    (gsh/bounding-box (get objects a-id))
        b-bb    (gsh/bounding-box (get objects b-id))
        first-bb  (if (< (:x a-bb) (:x b-bb)) a-bb b-bb)
        second-bb (if (< (:x a-bb) (:x b-bb)) b-bb a-bb)]

    (t/is (nil? (:error out)))
    (t/is (close-to? (:x first-bb) (:x card-bb)))
    (t/is (close-to? (:y first-bb) (:y card-bb)))
    (t/is (close-to? (:x second-bb) (+ (:x first-bb) 50 10)))
    (t/is (close-to? (:y second-bb) (:y first-bb)))
    (t/is (close-to? (:width card-bb) 110))
    (t/is (close-to? (:height card-bb) 50))))

(t/deftest flex-column-stacks-children
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-board :page-id pid :ref "card"
                   :x 0 :y 0 :width 300 :height 200}
                  {:op :set-layout :page-id pid :shape-id "card"
                   :layout "flex"
                   :attrs {:dir "column"
                           :row-gap 20
                           :column-gap 20}}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "a"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "b"
                   :x 0 :y 0 :width 50 :height 50}])
        after   (get-file! prof file-id)
        objects (page-objects after pid)
        a-id    (-> (result-by-ref out "a") :id)
        b-id    (-> (result-by-ref out "b") :id)
        a-bb    (gsh/bounding-box (get objects a-id))
        b-bb    (gsh/bounding-box (get objects b-id))
        first-bb  (if (< (:y a-bb) (:y b-bb)) a-bb b-bb)
        second-bb (if (< (:y a-bb) (:y b-bb)) b-bb a-bb)]

    (t/is (nil? (:error out)))
    (t/is (close-to? (:x second-bb) (:x first-bb)))
    (t/is (close-to? (:y second-bb) (+ (:y first-bb) 50 20)))))

(t/deftest grid-columns-place-children
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-board :page-id pid :ref "card"
                   :x 0 :y 0 :width 300 :height 200}
                  {:op :set-layout :page-id pid :shape-id "card"
                   :layout "grid"
                   :attrs {:rows [{:type "fixed" :value 100}
                                  {:type "fixed" :value 100}]
                           :columns [{:type "fixed" :value 100}
                                     {:type "fixed" :value 100}]}}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "a"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "b"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "c"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :set-grid-cell :page-id pid :shape-id "a"
                   :row 1 :column 1}
                  {:op :set-grid-cell :page-id pid :shape-id "b"
                   :row 1 :column 2}
                  {:op :set-grid-cell :page-id pid :shape-id "c"
                   :row 2 :column 1}])
        after   (get-file! prof file-id)
        objects (page-objects after pid)
        card-id (-> (result-by-ref out "card") :id)
        a-bb    (gsh/bounding-box (get objects (-> (result-by-ref out "a") :id)))
        b-bb    (gsh/bounding-box (get objects (-> (result-by-ref out "b") :id)))
        c-bb    (gsh/bounding-box (get objects (-> (result-by-ref out "c") :id)))
        card-bb (gsh/bounding-box (get objects card-id))]

    (t/is (nil? (:error out)))
    (t/is (close-to? (:x a-bb) (:x card-bb)))
    (t/is (close-to? (:y a-bb) (:y card-bb)))
    (t/is (close-to? (:x b-bb) (+ (:x a-bb) 100)))
    (t/is (close-to? (:y b-bb) (:y a-bb)))
    (t/is (close-to? (:y c-bb) (+ (:y a-bb) 100)))
    (t/is (close-to? (:x c-bb) (:x a-bb)))))

(t/deftest group-wraps-selected-shapes
  (let [prof     (th/create-profile* 1 {:is-active true})
        file     (create-file! prof)
        file-id  (:id file)
        before   (get-file! prof file-id)
        pid      (page-id before)
        out      (apply-ops!
                  prof file-id
                  [{:op :add-rectangle :page-id pid :ref "a"
                    :x 10 :y 20 :width 100 :height 50}
                   {:op :add-rectangle :page-id pid :ref "b"
                    :x 200 :y 100 :width 50 :height 30}
                   {:op :group :page-id pid :shape-ids ["a" "b"]
                    :name "Pair" :ref "grp"}])
        after    (get-file! prof file-id)
        objects  (page-objects after pid)
        a-id     (-> (result-by-ref out "a") :id)
        b-id     (-> (result-by-ref out "b") :id)
        group-id (-> (result-by-ref out "grp") :id)
        group    (get objects group-id)
        a        (get objects a-id)
        b        (get objects b-id)
        selrect  (:selrect group)]

    (t/is (nil? (:error out)))
    (t/is (= :group (:type group)))
    (t/is (= "Pair" (:name group)))
    (t/is (= [a-id b-id] (:shapes group)))
    (t/is (= group-id (:parent-id a)))
    (t/is (= group-id (:parent-id b)))
    (t/is (close-to? (:x selrect) 10))
    (t/is (close-to? (:y selrect) 20))
    (t/is (close-to? (:width selrect) 240))
    (t/is (close-to? (:height selrect) 110))))

(t/deftest ungroup-restores-children-to-parent
  (let [prof     (th/create-profile* 1 {:is-active true})
        file     (create-file! prof)
        file-id  (:id file)
        before   (get-file! prof file-id)
        pid      (page-id before)
        out      (apply-ops!
                  prof file-id
                  [{:op :add-rectangle :page-id pid :ref "a"
                    :x 10 :y 20 :width 100 :height 50}
                   {:op :add-rectangle :page-id pid :ref "b"
                    :x 200 :y 100 :width 50 :height 30}
                   {:op :group :page-id pid :shape-ids ["a" "b"]
                    :ref "grp"}])
        a-id     (-> (result-by-ref out "a") :id)
        b-id     (-> (result-by-ref out "b") :id)
        group-id (-> (result-by-ref out "grp") :id)
        out2     (apply-ops!
                  prof file-id
                  [{:op :ungroup :page-id pid :shape-id group-id}])
        after    (get-file! prof file-id)
        objects  (page-objects after pid)
        root     (get objects uuid/zero)]

    (t/is (nil? (:error out)))
    (t/is (nil? (:error out2)))
    (t/is (not (contains? objects group-id)))
    (t/is (not (some #{group-id} (:shapes root))))
    (t/is (= [a-id b-id] (:shapes root)))
    (t/is (= uuid/zero (:parent-id (get objects a-id))))
    (t/is (= uuid/zero (:parent-id (get objects b-id))))))

(t/deftest group-missing-shape-fails-without-writes
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-rectangle :page-id pid :ref "a"
                   :x 0 :y 0 :width 10 :height 10}
                  {:op :group :page-id pid
                   :shape-ids ["a" (uuid/next)]}])
        after   (get-file! prof file-id)
        error   (:error out)]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (th/ex-of-code? error :invalid-op))
    (t/is (= (:revn before) (:revn after)))
    (t/is (= (page-objects before pid) (page-objects after pid)))))

(t/deftest clone-shape-duplicates-tree
  (let [prof     (th/create-profile* 1 {:is-active true})
        file     (create-file! prof)
        file-id  (:id file)
        before   (get-file! prof file-id)
        pid      (page-id before)
        out      (apply-ops!
                  prof file-id
                  [{:op :add-board :page-id pid :ref "card"
                    :x 0 :y 0 :width 300 :height 200 :name "Card"}
                   {:op :add-rectangle :page-id pid :parent-id "card" :ref "box"
                    :x 10 :y 20 :width 100 :height 50}
                   {:op :clone-shape :page-id pid :shape-id "card"
                    :delta-x 40 :ref "copy"}])
        after    (get-file! prof file-id)
        objects  (page-objects after pid)
        root     (get objects uuid/zero)
        card-id  (-> (result-by-ref out "card") :id)
        box-id   (-> (result-by-ref out "box") :id)
        copy-id  (-> (result-by-ref out "copy") :id)
        card     (get objects card-id)
        copy     (get objects copy-id)
        copy-box-id (first (:shapes copy))
        copy-box (get objects copy-box-id)]

    (t/is (nil? (:error out)))
    (t/is (not= card-id copy-id))
    (t/is (contains? objects copy-id))
    (t/is (= #{card-id copy-id} (set (:shapes root))))
    (t/is (= 2 (count (:shapes root))))
    (t/is (some? copy-box))
    (t/is (not= box-id copy-box-id))
    (t/is (= copy-id (:parent-id copy-box)))
    (t/is (close-to? (:x (:selrect copy)) 40))
    (t/is (close-to? (:x (:selrect card)) 0))
    (t/is (= [box-id] (:shapes card)))))

(t/deftest clone-shape-ref-can-be-updated-in-same-batch
  (let [prof     (th/create-profile* 1 {:is-active true})
        file     (create-file! prof)
        file-id  (:id file)
        before   (get-file! prof file-id)
        pid      (page-id before)
        out      (apply-ops!
                  prof file-id
                  [{:op :add-board :page-id pid :ref "card"
                    :x 0 :y 0 :width 300 :height 200 :name "Card"}
                   {:op :clone-shape :page-id pid :shape-id "card"
                    :delta-y 60 :ref "copy"}
                   {:op :update-shape :shape-id "copy"
                    :attrs {:name "Copy" :opacity 0.5}}])
        after    (get-file! prof file-id)
        objects  (page-objects after pid)
        card-id  (-> (result-by-ref out "card") :id)
        copy-id  (-> (result-by-ref out "copy") :id)
        card     (get objects card-id)
        copy     (get objects copy-id)]

    (t/is (nil? (:error out)))
    (t/is (not= card-id copy-id))
    (t/is (= "Card" (:name card)))
    (t/is (= "Copy" (:name copy)))
    (t/is (== 0.5 (:opacity copy)))
    (t/is (close-to? (:y (:selrect copy)) 60))))

(t/deftest clone-shape-unknown-id-is-validation-error
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :clone-shape :page-id pid :shape-id (uuid/next)}])
        after   (get-file! prof file-id)
        error   (:error out)]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (th/ex-of-code? error :invalid-op))
    (t/is (= (:revn before) (:revn after)))))

(t/deftest nested-layout-reflows-descendants
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-board :page-id pid :ref "outer"
                   :x 0 :y 0 :width 300 :height 200}
                  {:op :set-layout :page-id pid :shape-id "outer"
                   :layout "flex"
                   :attrs {:dir "row" :row-gap 10 :column-gap 10}}
                  {:op :add-board :page-id pid :parent-id "outer" :ref "inner"
                   :x 0 :y 0 :width 100 :height 100}
                  {:op :add-rectangle :page-id pid :parent-id "outer" :ref "left"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :set-layout :page-id pid :shape-id "inner"
                   :layout "flex"
                   :attrs {:dir "column" :row-gap 20 :column-gap 20}}
                  {:op :add-rectangle :page-id pid :parent-id "inner" :ref "bottom"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :add-rectangle :page-id pid :parent-id "inner" :ref "top"
                   :x 0 :y 0 :width 50 :height 50}])
        after   (get-file! prof file-id)
        objects (page-objects after pid)
        left-bb   (gsh/bounding-box (get objects (-> (result-by-ref out "left") :id)))
        inner-bb  (gsh/bounding-box (get objects (-> (result-by-ref out "inner") :id)))
        top-bb    (gsh/bounding-box (get objects (-> (result-by-ref out "top") :id)))
        bottom-bb (gsh/bounding-box (get objects (-> (result-by-ref out "bottom") :id)))]

    (t/is (nil? (:error out)))
    (t/is (close-to? (:x left-bb) 0))
    (t/is (close-to? (:x inner-bb) 60))
    (t/is (close-to? (:y inner-bb) 0))
    (t/is (close-to? (:x top-bb) 60))
    (t/is (close-to? (:y top-bb) 0))
    (t/is (close-to? (:x bottom-bb) 60))
    (t/is (close-to? (:y bottom-bb) 70))))

(t/deftest reflow-does-not-touch-unrelated-shapes
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-rectangle :page-id pid :ref "free"
                   :x 400 :y 500 :width 70 :height 80}
                  {:op :add-board :page-id pid :ref "card"
                   :x 0 :y 0 :width 300 :height 200}
                  {:op :set-layout :page-id pid :shape-id "card"
                   :layout "flex"
                   :attrs {:dir "row" :row-gap 10 :column-gap 10}}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "a"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "b"
                   :x 0 :y 0 :width 50 :height 50}])
        after   (get-file! prof file-id)
        objects (page-objects after pid)
        free-bb (gsh/bounding-box (get objects (-> (result-by-ref out "free") :id)))
        a-bb    (gsh/bounding-box (get objects (-> (result-by-ref out "a") :id)))
        b-bb    (gsh/bounding-box (get objects (-> (result-by-ref out "b") :id)))]

    (t/is (nil? (:error out)))
    (t/is (close-to? (:x free-bb) 400))
    (t/is (close-to? (:y free-bb) 500))
    (t/is (close-to? (:width free-bb) 70))
    (t/is (close-to? (:height free-bb) 80))
    (t/is (close-to? (min (:x a-bb) (:x b-bb)) 0))
    (t/is (close-to? (max (:x a-bb) (:x b-bb)) 60))
    (t/is (close-to? (:y a-bb) 0))))

(t/deftest add-svg-creates-shapes-tree
  (let [prof     (th/create-profile* 1 {:is-active true})
        file     (create-file! prof)
        file-id  (:id file)
        before   (get-file! prof file-id)
        pid      (page-id before)
        out      (apply-ops!
                  prof file-id
                  [{:op :add-svg :page-id pid :ref "icon"
                    :x 10 :y 20
                    :svg (str "<svg viewBox='0 0 100 50'>"
                              "<rect x='0' y='0' width='100' height='50' fill='#FF0000'/>"
                              "<circle cx='25' cy='25' r='10'/>"
                              "</svg>")}])
        after    (get-file! prof file-id)
        objects  (page-objects after pid)
        root-id  (-> (result-by-ref out "icon") :id)
        root     (get objects root-id)
        selrect  (:selrect root)
        visible  (remove :hidden (map #(get objects %) (:shapes root)))
        rect     (first (filter #(= :rect (:type %)) visible))
        circle   (first (filter #(= :circle (:type %)) visible))]

    (t/is (nil? (:error out)))
    (t/is (= :group (:type root)))
    (t/is (close-to? (:x selrect) 10))
    (t/is (close-to? (:y selrect) 20))
    (t/is (close-to? (:width selrect) 100))
    (t/is (close-to? (:height selrect) 50))
    (t/is (some? rect))
    (t/is (some? circle))
    (t/is (= root-id (:parent-id rect)))
    (t/is (= root-id (:parent-id circle)))))

(t/deftest malformed-svg-is-validation-error
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-svg :page-id pid :x 0 :y 0 :svg "<svg"}])
        after   (get-file! prof file-id)
        error   (:error out)]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (th/ex-of-code? error :invalid-op))
    (t/is (= (:revn before) (:revn after)))
    (t/is (= (page-objects before pid) (page-objects after pid)))))

(t/deftest doctype-and-entity-svg-is-validation-error
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)]
    (doseq [svg ["<!DOCTYPE svg><svg xmlns='http://www.w3.org/2000/svg'/>"
                 (str "<!DOCTYPE svg [ <!ENTITY xxe SYSTEM 'file:///etc/passwd'> ]>"
                      "<svg xmlns='http://www.w3.org/2000/svg'><text>&xxe;</text></svg>")]]
      (let [out   (apply-ops! prof file-id
                              [{:op :add-svg :page-id pid :x 0 :y 0 :svg svg}])
            after (get-file! prof file-id)
            error (:error out)]
        (t/is (some? error))
        (t/is (th/ex-of-type? error :validation))
        (t/is (th/ex-of-code? error :invalid-op))
        (t/is (= (:revn before) (:revn after)))
        (t/is (= (page-objects before pid) (page-objects after pid)))))))

(t/deftest add-svg-preserves-namespaced-attributes
  (let [svg  (str "<svg xmlns='http://www.w3.org/2000/svg'"
                  " xmlns:xlink='http://www.w3.org/1999/xlink'"
                  " xmlns:inkscape='http://www.inkscape.org/namespaces/inkscape'"
                  " viewBox='0 0 20 10'>"
                  "<g inkscape:label='Layer 1'>"
                  "<rect xlink:href='#target' width='20' height='10'/>"
                  "</g>"
                  "</svg>")
        data (mcp.svg/parse-svg "icon" svg)
        group (first (:content data))
        rect  (first (:content group))]
    (t/is (= :svg (:tag data)))
    (t/is (= "0 0 20 10" (get-in data [:attrs :viewBox])))
    (t/is (not (contains? (:attrs data) :xmlns)))
    (t/is (not (contains? (:attrs data) :xmlns:xlink)))
    (t/is (= "Layer 1" (get-in group [:attrs :inkscape:label])))
    (t/is (not (contains? (:attrs group) :xmlns:inkscape)))
    (t/is (= "#target" (get-in rect [:attrs :xlink:href])))))

(t/deftest add-svg-op-uses-inkscape-label-for-group-name
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-svg :page-id pid :ref "icon" :x 0 :y 0
                   :svg (str "<svg xmlns='http://www.w3.org/2000/svg'"
                             " xmlns:inkscape='http://www.inkscape.org/namespaces/inkscape'"
                             " viewBox='0 0 20 10'>"
                             "<g inkscape:label='Layer 1'>"
                             "<rect width='20' height='10'/>"
                             "</g>"
                             "</svg>")}])
        after   (get-file! prof file-id)
        objects (page-objects after pid)
        root-id (-> (result-by-ref out "icon") :id)
        root    (get objects root-id)
        groups  (->> (:shapes root)
                     (map #(get objects %))
                     (remove :hidden)
                     (filter #(= :group (:type %))))]

    (t/is (nil? (:error out)))
    (t/is (some #(= "Layer 1" (:name %)) groups))))

(t/deftest svg-with-parent-boards-parent
  (let [prof     (th/create-profile* 1 {:is-active true})
        file     (create-file! prof)
        file-id  (:id file)
        before   (get-file! prof file-id)
        pid      (page-id before)
        out      (apply-ops!
                  prof file-id
                  [{:op :add-board :page-id pid :ref "board"
                    :x 0 :y 0 :width 400 :height 300}
                   {:op :add-svg :page-id pid :parent-id "board" :ref "icon"
                    :x 5 :y 6
                    :svg "<svg viewBox='0 0 20 10'><rect x='0' y='0' width='20' height='10'/></svg>"}])
        after    (get-file! prof file-id)
        objects  (page-objects after pid)
        board-id (-> (result-by-ref out "board") :id)
        icon-id  (-> (result-by-ref out "icon") :id)
        icon     (get objects icon-id)
        board    (get objects board-id)
        child-ids (:shapes icon)
        children (map #(get objects %) child-ids)]

    (t/is (nil? (:error out)))
    (t/is (= board-id (:parent-id icon)))
    (t/is (= board-id (:frame-id icon)))
    (t/is (some #{icon-id} (:shapes board)))
    (t/is (seq children))
    (t/is (every? #(= icon-id (:parent-id %)) children))
    (t/is (every? #(= board-id (:frame-id %)) children))))

;; --- COMPONENTS AND LIBRARY ASSETS

(defn- create-component-ops
  [pid]
  [{:op :add-board :page-id pid :ref "card"
    :x 0 :y 0 :width 300 :height 200 :name "Card"}
   {:op :add-rectangle :page-id pid :parent-id "card" :ref "box"
    :x 10 :y 20 :width 100 :height 50}
   {:op :create-component :page-id pid :shape-ids ["card"]
    :name "Button" :ref "comp"}])

(t/deftest create-component-from-board
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops! prof file-id (create-component-ops pid))
        after   (get-file! prof file-id)
        res     (result-by-ref out "comp")
        comp-id (:id res)
        root-id (:root-id res)
        comp    (get-in after [:data :components comp-id])
        board-id (-> (result-by-ref out "card") :id)
        box-id  (-> (result-by-ref out "box") :id)
        board   (get (page-objects after pid) board-id)]

    (t/is (nil? (:error out)))
    (t/is (= board-id root-id))
    (t/is (some? comp))
    (t/is (= "Button" (:name comp)))
    (t/is (= board-id (:main-instance-id comp)))
    (t/is (= pid (:main-instance-page comp)))
    (t/is (true? (:component-root board)))
    (t/is (true? (:main-instance board)))
    (t/is (= comp-id (:component-id board)))
    (t/is (= file-id (:component-file board)))
    (t/is (= "Button" (:name board)))
    (t/is (some #{box-id} (:shapes board)))))

(t/deftest create-component-from-multiple-shapes-creates-frame
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-rectangle :page-id pid :ref "a"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :add-rectangle :page-id pid :ref "b"
                   :x 100 :y 0 :width 50 :height 50}
                  {:op :create-component :page-id pid :shape-ids ["a" "b"]
                   :name "Pair" :ref "comp"}])
        after   (get-file! prof file-id)
        res     (result-by-ref out "comp")
        a-id    (-> (result-by-ref out "a") :id)
        b-id    (-> (result-by-ref out "b") :id)
        root-id (:root-id res)
        objects (page-objects after pid)
        root    (get objects root-id)
        comp    (get-in after [:data :components (:id res)])]

    (t/is (nil? (:error out)))
    (t/is (some? root))
    (t/is (= :frame (:type root)))
    (t/is (= root-id (:main-instance-id comp)))
    (t/is (= pid (:main-instance-page comp)))
    (t/is (true? (:component-root root)))
    (t/is (= (:id res) (:component-id root)))
    (t/is (= #{a-id b-id} (set (:shapes root))))))

(t/deftest instantiate-component-creates-copy
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 (concat
                  [{:op :add-page :name "Second" :ref "p2"}]
                  (create-component-ops pid)
                  [{:op :instantiate-component :page-id "p2"
                    :component-id "comp" :x 200 :y 200 :ref "inst"}]))
        after   (get-file! prof file-id)
        p2-id   (-> (result-by-ref out "p2") :id)
        comp-id (-> (result-by-ref out "comp") :id)
        board-id (-> (result-by-ref out "card") :id)
        box-id  (-> (result-by-ref out "box") :id)
        inst-id (-> (result-by-ref out "inst") :id)
        p1-objs (page-objects after pid)
        p2-objs (page-objects after p2-id)
        inst    (get p2-objs inst-id)
        main    (get p1-objs board-id)
        children (map #(get p2-objs %) (:shapes inst))]

    (t/is (nil? (:error out)))
    (t/is (some? inst))
    (t/is (not= board-id inst-id))
    (t/is (= :frame (:type inst)))
    (t/is (= comp-id (:component-id inst)))
    (t/is (= file-id (:component-file inst)))
    (t/is (true? (:component-root inst)))
    (t/is (close-to? (:x (:selrect inst)) 200))
    (t/is (close-to? (:y (:selrect inst)) 200))
    (t/is (seq children))
    (t/is (every? #(= inst-id (:parent-id %)) children))
    (t/is (not (some #{box-id} (map :id children))))
    ;; main instance untouched
    (t/is (= [box-id] (:shapes main)))
    (t/is (true? (:main-instance main)))
    (t/is (= board-id
             (:main-instance-id (get-in after [:data :components comp-id]))))))

(defn- link-file-to-library!
  [prof file-id library-id]
  (th/command! {::th/type :link-file-to-library
                ::rpc/profile-id (:id prof)
                :file-id file-id
                :library-id library-id}))

(t/deftest instantiate-component-from-connected-library
  (let [prof       (th/create-profile* 1 {:is-active true})
        lib-file   (create-file! prof)
        lib-id     (:id lib-file)
        lib-before (get-file! prof lib-id)
        lib-pid    (page-id lib-before)
        lib-out    (apply-ops! prof lib-id (create-component-ops lib-pid))
        lib-comp   (-> (result-by-ref lib-out "comp") :id)
        file       (create-file! prof)
        file-id    (:id file)
        link-out   (link-file-to-library! prof file-id lib-id)
        before     (get-file! prof file-id)
        pid        (page-id before)
        out        (apply-ops!
                    prof file-id
                    [{:op :instantiate-component :page-id pid
                      :component-id lib-comp :x 50 :y 60 :ref "inst"}])
        after      (get-file! prof file-id)
        inst-id    (-> (result-by-ref out "inst") :id)
        inst       (get (page-objects after pid) inst-id)]

    (t/is (nil? (:error lib-out)))
    (t/is (nil? (:error link-out)))
    (t/is (nil? (:error out)))
    (t/is (some? inst))
    (t/is (= lib-comp (:component-id inst)))
    (t/is (= lib-id (:component-file inst)))
    (t/is (true? (:component-root inst)))
    (t/is (seq (:shapes inst)))
    (t/is (not (contains? (get-in after [:data :components]) lib-comp)))))

(t/deftest detach-component-removes-links
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 (concat
                  [{:op :add-page :name "Second" :ref "p2"}]
                  (create-component-ops pid)
                  [{:op :instantiate-component :page-id "p2"
                    :component-id "comp" :x 200 :y 200 :ref "inst"}]))
        p2-id   (-> (result-by-ref out "p2") :id)
        inst-id (-> (result-by-ref out "inst") :id)
        out2    (apply-ops!
                 prof file-id
                 [{:op :detach-component :page-id p2-id :shape-id inst-id}])
        after   (get-file! prof file-id)
        objects (page-objects after p2-id)
        inst    (get objects inst-id)
        ids     (cfh/get-children-ids-with-self objects inst-id)
        shapes  (map #(get objects %) ids)]

    (t/is (nil? (:error out)))
    (t/is (nil? (:error out2)))
    (t/is (some? inst))
    (t/is (seq ids))
    (t/is (every? #(nil? (:component-id %)) shapes))
    (t/is (every? #(nil? (:component-root %)) shapes))
    (t/is (every? #(nil? (:shape-ref %)) shapes))))

(t/deftest add-update-delete-library-color-and-typography
  (let [prof     (th/create-profile* 1 {:is-active true})
        file     (create-file! prof)
        file-id  (:id file)
        out      (apply-ops!
                  prof file-id
                  [{:op :add-library-color :name "Brand Red"
                    :color "#FF0000" :opacity 0.5 :ref "red"}
                   {:op :add-library-typography :name "Heading"
                    :attrs {:font-family "Inter" :font-id "inter"
                            :font-variant-id "regular" :font-size 24
                            :font-weight 700 :line-height "1.2"
                            :letter-spacing 0 :text-transform "none"}
                    :ref "typo"}
                   {:op :add-library-typography :name "Body"
                    :attrs {:font-family "Inter" :font-size 16
                            :font-weight 400 :line-height "1.5"
                            :letter-spacing 0 :text-transform "none"}
                    :ref "body"}])
        after1   (get-file! prof file-id)
        color-id (-> (result-by-ref out "red") :id)
        typo-id  (-> (result-by-ref out "typo") :id)
        body-id  (-> (result-by-ref out "body") :id)
        color1   (get-in after1 [:data :colors color-id])
        typo1    (get-in after1 [:data :typographies typo-id])
        body1    (get-in after1 [:data :typographies body-id])
        out2     (apply-ops!
                  prof file-id
                  [{:op :update-library-color :color-id color-id
                    :attrs {:name "Brand Blue" :color "#0000FF" :opacity 0.25}}
                   {:op :update-library-typography :typography-id typo-id
                    :attrs {:font-size 32 :font-weight 600}}])
        after2   (get-file! prof file-id)
        color2   (get-in after2 [:data :colors color-id])
        typo2    (get-in after2 [:data :typographies typo-id])
        out3     (apply-ops!
                  prof file-id
                  [{:op :delete-library-color :color-id color-id}
                   {:op :delete-library-typography :typography-id typo-id}])
        after3   (get-file! prof file-id)]

    (t/is (nil? (:error out)))
    (t/is (= "Brand Red" (:name color1)))
    (t/is (= "#FF0000" (:color color1)))
    (t/is (== 0.5 (:opacity color1)))
    (t/is (= "Heading" (:name typo1)))
    (t/is (= "Inter" (:font-family typo1)))
    (t/is (= "inter" (:font-id typo1)))
    (t/is (= "24" (:font-size typo1)))
    (t/is (= "700" (:font-weight typo1)))
    (t/is (not (contains? typo1 :text-decoration)))
    (t/is (= "sourcesanspro" (:font-id body1)))
    (t/is (= "regular" (:font-variant-id body1)))

    (t/is (nil? (:error out2)))
    (t/is (= "Brand Blue" (:name color2)))
    (t/is (= "#0000FF" (:color color2)))
    (t/is (== 0.25 (:opacity color2)))
    (t/is (= "32" (:font-size typo2)))
    (t/is (= "600" (:font-weight typo2)))

    (t/is (nil? (:error out3)))
    (t/is (not (contains? (get-in after3 [:data :colors]) color-id)))
    (t/is (not (contains? (get-in after3 [:data :typographies]) typo-id)))
    (t/is (some? (get-in after3 [:data :typographies] body-id)))))

(t/deftest delete-component-marks-or-removes
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops! prof file-id (create-component-ops pid))
        comp-id (-> (result-by-ref out "comp") :id)
        out2    (apply-ops!
                 prof file-id
                 [{:op :delete-component :component-id comp-id}])
        after   (get-file! prof file-id)
        comp    (get-in after [:data :components comp-id])]

    (t/is (nil? (:error out)))
    (t/is (nil? (:error out2)))
    (t/is (or (nil? comp) (true? (:deleted comp))))
    (t/is (nil? (ctkl/get-component (:data after) comp-id)))))

(t/deftest invalid-component-id-raises-validation-without-writes
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)]
    (doseq [op [{:op :instantiate-component :page-id pid
                 :component-id (uuid/next) :x 0 :y 0}
                {:op :delete-component :component-id (uuid/next)}
                {:op :create-component :page-id pid
                 :shape-ids [(uuid/next)] :name "Bad"}]]
      (let [out   (apply-ops! prof file-id [op])
            after (get-file! prof file-id)
            error (:error out)]
        (t/is (some? error))
        (t/is (th/ex-of-type? error :validation))
        (t/is (th/ex-of-code? error :invalid-op))
        (t/is (= (:revn before) (:revn after)))
        (t/is (= (page-objects before pid) (page-objects after pid)))))))

(t/deftest invalid-library-asset-op-raises-validation-without-writes
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)]
    (doseq [op [{:op :update-library-color :color-id (uuid/next)
                 :attrs {:name "X"}}
                {:op :delete-library-color :color-id (uuid/next)}
                {:op :update-library-typography :typography-id (uuid/next)
                 :attrs {:font-size 20}}
                {:op :delete-library-typography :typography-id (uuid/next)}
                {:op :add-library-color :name "Bad" :color "not-a-color"}
                {:op :add-library-typography :name "Bad"
                 :attrs {:font-family "Inter"}}]]
      (let [out   (apply-ops! prof file-id [op])
            after (get-file! prof file-id)
            error (:error out)]
        (t/is (some? error))
        (t/is (th/ex-of-type? error :validation))
        (t/is (th/ex-of-code? error :invalid-op))
        (t/is (= (:revn before) (:revn after)))
        (t/is (= (get-in before [:data :colors])
                 (get-in after [:data :colors])))
        (t/is (= (get-in before [:data :typographies])
                 (get-in after [:data :typographies])))))))

(t/deftest multi-page-batch-around-create-component
  (let [prof     (th/create-profile* 1 {:is-active true})
        file     (create-file! prof)
        file-id  (:id file)
        before   (get-file! prof file-id)
        pid      (page-id before)
        out      (apply-ops!
                  prof file-id
                  [{:op :add-board :page-id pid :ref "p-board"
                    :x 0 :y 0 :width 100 :height 100 :name "P Board"}
                   {:op :add-page :name "Second" :ref "p2"}
                   {:op :add-board :page-id "p2" :ref "q-card"
                    :x 0 :y 0 :width 200 :height 150 :name "Q Card"}
                   {:op :create-component :page-id pid :shape-ids ["p-board"]
                    :name "P Comp" :ref "comp"}
                   {:op :add-rectangle :page-id "p2" :parent-id "q-card"
                    :ref "q-child" :x 10 :y 10 :width 40 :height 30}])
        after    (get-file! prof file-id)
        p2-id    (-> (result-by-ref out "p2") :id)
        q-card   (-> (result-by-ref out "q-card") :id)
        q-child  (-> (result-by-ref out "q-child") :id)
        p-board  (-> (result-by-ref out "p-board") :id)
        comp-id  (-> (result-by-ref out "comp") :id)
        p-objs   (page-objects after pid)
        q-objs   (page-objects after p2-id)]

    (t/is (nil? (:error out)))
    (t/is (contains? q-objs q-card))
    (t/is (contains? q-objs q-child))
    (t/is (= q-card (:parent-id (get q-objs q-child))))
    (t/is (= q-card (:frame-id (get q-objs q-child))))
    (t/is (not (contains? q-objs p-board)))
    (t/is (contains? p-objs p-board))
    (t/is (true? (:component-root (get p-objs p-board))))
    (t/is (= comp-id (:component-id (get p-objs p-board))))
    (t/is (= pid (:main-instance-page (get-in after [:data :components comp-id]))))))

;; --- TOKENS

(t/deftest add-token-set-token-and-theme
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-token-set :name "core" :ref "core"}
                  {:op :add-token :set-id "core" :name "color.primary"
                   :type "color" :value "#FF0000"}
                  {:op :add-token-theme :group "default" :name "light"
                   :sets ["core"]}])
        defs    (get-token-defs prof file-id)
        after   (get-file! prof file-id)
        lib     (get-in after [:data :tokens-lib])]
    (t/is (nil? (:error out)))
    (t/is (= ["core"] (mapv :name (:sets defs))))
    (t/is (= ["color.primary"] (vec (mapcat :token-names (:sets defs)))))
    (t/is (= "#FF0000" (:value (first (:tokens defs)))))
    (t/is (= :color (:type (first (:tokens defs)))))
    (t/is (= ["light"] (mapv :name (:themes defs))))
    (t/is (= ["default"] (mapv :group (:themes defs))))
    (t/is (= ["core"] (vec (:sets (first (:themes defs))))))

    (t/is (some? lib))
    (t/is (= ["core"] (vec (ctob/get-set-names lib))))
    (let [token-set (first (ctob/get-sets lib))
          tokens    (ctob/get-tokens lib (ctob/get-id token-set))]
      (t/is (= "#FF0000" (get-in tokens ["color.primary" :value])))
      (t/is (= :color (get-in tokens ["color.primary" :type]))))
    (let [themes (vec (ctob/get-themes-no-hidden lib))
          theme  (first themes)]
      (t/is (= 1 (count themes)))
      (t/is (= "default" (:group theme)))
      (t/is (= "light" (:name theme)))
      (t/is (= #{"core"} (:sets theme))))))

(t/deftest apply-color-token-to-rectangle
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-token-set :name "core" :ref "core"}
                  {:op :add-token :set-id "core" :name "color.primary"
                   :type :color :value "#FF0000"}
                  {:op :set-token-set-active :set-id "core" :active true}
                  {:op :add-rectangle :page-id pid :ref "rect"
                   :x 0 :y 0 :width 50 :height 50 :fills []}
                  {:op :apply-token :shape-id "rect"
                   :token-name "color.primary" :properties ["fill"]}])
        after   (get-file! prof file-id)
        rect-id (-> (result-by-ref out "rect") :id)
        rect    (get (page-objects after pid) rect-id)]
    (t/is (nil? (:error out)))
    (t/is (= "#FF0000" (get-in rect [:fills 0 :fill-color])))
    (t/is (= "color.primary" (get-in rect [:applied-tokens :fill])))))

(t/deftest apply-token-resolves-reference
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-token-set :name "core" :ref "core"}
                  {:op :add-token :set-id "core" :name "color.primary"
                   :type :color :value "#FF0000"}
                  {:op :add-token :set-id "core" :name "color.accent"
                   :type :color :value "{color.primary}"}
                  {:op :set-token-set-active :set-id "core" :active true}
                  {:op :add-rectangle :page-id pid :ref "rect"
                   :x 0 :y 0 :width 50 :height 50 :fills []}
                  {:op :apply-token :shape-id "rect"
                   :token-name "color.accent" :properties [:fill]}])
        after   (get-file! prof file-id)
        rect-id (-> (result-by-ref out "rect") :id)
        rect    (get (page-objects after pid) rect-id)]
    (t/is (nil? (:error out)))
    (t/is (= "#FF0000" (get-in rect [:fills 0 :fill-color])))
    (t/is (= "color.accent" (get-in rect [:applied-tokens :fill])))))

(t/deftest apply-token-cycle-is-validation-error
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-token-set :name "core" :ref "core"}
                  {:op :add-token :set-id "core" :name "a"
                   :type :color :value "{b}"}
                  {:op :add-token :set-id "core" :name "b"
                   :type :color :value "{a}"}
                  {:op :set-token-set-active :set-id "core" :active true}
                  {:op :add-rectangle :page-id pid :ref "rect"
                   :x 0 :y 0 :width 50 :height 50 :fills []}
                  {:op :apply-token :shape-id "rect"
                   :token-name "a" :properties [:fill]}])
        after   (get-file! prof file-id)
        error   (:error out)]
    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (th/ex-of-code? error :invalid-op))
    (t/is (re-find #"(?i)cycle" (str (:hint (ex-data error)))))
    (t/is (= (:revn before) (:revn after)))))

(t/deftest apply-unknown-token-is-validation-error
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-token-set :name "core" :ref "core"}
                  {:op :set-token-set-active :set-id "core" :active true}
                  {:op :add-rectangle :page-id pid :ref "rect"
                   :x 0 :y 0 :width 50 :height 50 :fills []}
                  {:op :apply-token :shape-id "rect"
                   :token-name "color.missing" :properties [:fill]}])
        after   (get-file! prof file-id)
        error   (:error out)]
    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (th/ex-of-code? error :invalid-op))
    (t/is (= (:revn before) (:revn after)))))

(t/deftest apply-token-missing-reference-is-validation-error
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-token-set :name "core" :ref "core"}
                  {:op :add-token :set-id "core" :name "color.broken"
                   :type :color :value "{color.nope}"}
                  {:op :set-token-set-active :set-id "core" :active true}
                  {:op :add-rectangle :page-id pid :ref "rect"
                   :x 0 :y 0 :width 50 :height 50 :fills []}
                  {:op :apply-token :shape-id "rect"
                   :token-name "color.broken" :properties [:fill]}])
        after   (get-file! prof file-id)
        error   (:error out)]
    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (th/ex-of-code? error :invalid-op))
    (t/is (re-find #"color\.nope" (str (:hint (ex-data error)))))
    (t/is (= (:revn before) (:revn after)))))

(t/deftest removing-token-binding-by-setting-property
  (let [prof     (th/create-profile* 1 {:is-active true})
        file     (create-file! prof)
        file-id  (:id file)
        before   (get-file! prof file-id)
        pid      (page-id before)
        out      (apply-ops!
                  prof file-id
                  [{:op :add-token-set :name "core" :ref "core"}
                   {:op :add-token :set-id "core" :name "color.primary"
                    :type :color :value "#FF0000"}
                   {:op :set-token-set-active :set-id "core" :active true}
                   {:op :add-rectangle :page-id pid :ref "rect"
                    :x 0 :y 0 :width 50 :height 50 :fills []}
                   {:op :apply-token :shape-id "rect"
                    :token-name "color.primary" :properties [:fill]}])
        rect-id  (-> (result-by-ref out "rect") :id)
        out2     (apply-ops!
                  prof file-id
                  [{:op :update-shape :shape-id rect-id
                    :attrs {:fills [{:fill-color "#000000"
                                     :fill-opacity 1}]}}])
        after    (get-file! prof file-id)
        rect     (get (page-objects after pid) rect-id)]
    (t/is (nil? (:error out)))
    (t/is (nil? (:error out2)))
    (t/is (= "#000000" (get-in rect [:fills 0 :fill-color])))
    (t/is (not (contains? (:applied-tokens rect) :fill)))))

(t/deftest apply-dimension-token-xy-updates-geometry
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-token-set :name "core" :ref "core"}
                  {:op :add-token :set-id "core" :name "offset"
                   :type :dimensions :value 100}
                  {:op :set-token-set-active :set-id "core" :active true}
                  {:op :add-rectangle :page-id pid :ref "rect"
                   :x 10 :y 20 :width 50 :height 30 :fills []}
                  {:op :apply-token :shape-id "rect"
                   :token-name "offset" :properties ["x" "y"]}])
        after   (get-file! prof file-id)
        rect-id (-> (result-by-ref out "rect") :id)
        rect    (get (page-objects after pid) rect-id)
        selrect (:selrect rect)]
    (t/is (nil? (:error out)))
    (t/is (close-to? (:x selrect) 100))
    (t/is (close-to? (:y selrect) 100))
    (t/is (= "offset" (get-in rect [:applied-tokens :x])))
    (t/is (= "offset" (get-in rect [:applied-tokens :y])))))

(t/deftest apply-dimension-token-width-updates-geometry
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-token-set :name "core" :ref "core"}
                  {:op :add-token :set-id "core" :name "size.width"
                   :type :dimensions :value 200}
                  {:op :set-token-set-active :set-id "core" :active true}
                  {:op :add-rectangle :page-id pid :ref "rect"
                   :x 10 :y 20 :width 50 :height 30 :fills []}
                  {:op :apply-token :shape-id "rect"
                   :token-name "size.width" :properties [:width]}])
        after   (get-file! prof file-id)
        rect-id (-> (result-by-ref out "rect") :id)
        rect    (get (page-objects after pid) rect-id)
        selrect (:selrect rect)]
    (t/is (nil? (:error out)))
    (t/is (close-to? (:width selrect) 200))
    (t/is (close-to? (:height selrect) 30))
    (t/is (close-to? (:x selrect) 10))
    (t/is (close-to? (:y selrect) 20))
    (t/is (= "size.width" (get-in rect [:applied-tokens :width])))))

(t/deftest apply-spacing-token-rejects-non-numeric-value
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-token-set :name "core" :ref "core"}
                  {:op :add-token :set-id "core" :name "space.bad"
                   :type :spacing :value "auto"}
                  {:op :set-token-set-active :set-id "core" :active true}
                  {:op :add-board :page-id pid :ref "board"
                   :x 0 :y 0 :width 200 :height 100}
                  {:op :set-layout :shape-id "board" :layout :flex
                   :attrs {}}
                  {:op :apply-token :shape-id "board"
                   :token-name "space.bad" :properties [:row-gap]}])
        after   (get-file! prof file-id)
        error   (:error out)]
    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (th/ex-of-code? error :invalid-op))
    (t/is (= (:revn before) (:revn after)))))

(t/deftest apply-spacing-token-requires-layout-shape
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-token-set :name "core" :ref "core"}
                  {:op :add-token :set-id "core" :name "space.sm"
                   :type :spacing :value 16}
                  {:op :set-token-set-active :set-id "core" :active true}
                  {:op :add-rectangle :page-id pid :ref "rect"
                   :x 0 :y 0 :width 50 :height 50 :fills []}
                  {:op :apply-token :shape-id "rect"
                   :token-name "space.sm" :properties [:row-gap]}])
        after   (get-file! prof file-id)
        error   (:error out)]
    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (th/ex-of-code? error :invalid-op))
    (t/is (= (:revn before) (:revn after)))))

;; --- MEDIA

(defn- create-media!
  [file-id]
  (let [storage (-> (:app.storage/storage th/*system*)
                    (stt/configure-storage-backend))
        sobject (sto/put-object! storage {::sto/content (sto/content "media-bytes")
                                          :content-type "image/png"
                                          :bucket "file-media-object"})]
    (th/create-file-media-object* {:file-id file-id
                                   :media-id (:id sobject)
                                   :name "photo.png"
                                   :width 200
                                   :height 100
                                   :mtype "image/png"})))

(t/deftest add-image-creates-rectangle-with-image-fill
  (let [prof     (th/create-profile* 1 {:is-active true})
        file     (create-file! prof)
        file-id  (:id file)
        before   (get-file! prof file-id)
        pid      (page-id before)
        media    (create-media! file-id)
        out      (apply-ops!
                  prof file-id
                  [{:op :add-image :page-id pid :ref "img"
                    :x 10 :y 20 :width 200 :height 100
                    :media-id (:id media)
                    :keep-aspect-ratio true}])
        after    (get-file! prof file-id)
        img-id   (-> (result-by-ref out "img") :id)
        shape    (get (page-objects after pid) img-id)
        selrect  (:selrect shape)
        fill     (first (:fills shape))
        image    (:fill-image fill)]

    (t/is (nil? (:error out)))
    (t/is (= :rect (:type shape)))
    (t/is (close-to? (:x selrect) 10))
    (t/is (close-to? (:y selrect) 20))
    (t/is (close-to? (:width selrect) 200))
    (t/is (close-to? (:height selrect) 100))
    (t/is (= 1 (count (:fills shape))))
    (t/is (= (:id media) (:id image)))
    (t/is (= 200 (:width image)))
    (t/is (= 100 (:height image)))
    (t/is (= "image/png" (:mtype image)))
    (t/is (true? (:keep-aspect-ratio image)))))

(t/deftest set-image-fill-updates-existing-rectangle
  (let [prof     (th/create-profile* 1 {:is-active true})
        file     (create-file! prof)
        file-id  (:id file)
        before   (get-file! prof file-id)
        pid      (page-id before)
        media    (create-media! file-id)
        add-out  (apply-ops!
                  prof file-id
                  [{:op :add-rectangle :page-id pid :ref "box"
                    :x 0 :y 0 :width 50 :height 50
                    :fills [{:fill-color "#FF0000" :fill-opacity 1}]}])
        box-id   (-> (result-by-ref add-out "box") :id)
        out      (apply-ops!
                  prof file-id
                  [{:op :set-image-fill :page-id pid :shape-id box-id
                    :media-id (:id media)
                    :keep-aspect-ratio false}])
        after    (get-file! prof file-id)
        shape    (get (page-objects after pid) box-id)
        fill     (first (:fills shape))
        image    (:fill-image fill)]

    (t/is (nil? (:error add-out)))
    (t/is (nil? (:error out)))
    (t/is (= 1 (count (:fills shape))))
    (t/is (= (:id media) (:id image)))
    (t/is (= 200 (:width image)))
    (t/is (= 100 (:height image)))
    (t/is (= "image/png" (:mtype image)))
    (t/is (false? (:keep-aspect-ratio image)))))

(t/deftest add-image-with-unknown-media-id-fails-batch-without-writes
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-rectangle :page-id pid :ref "box"
                   :x 0 :y 0 :width 10 :height 10}
                  {:op :add-image :page-id pid :ref "img"
                   :x 0 :y 0 :width 10 :height 10
                   :media-id (uuid/next)}])
        after   (get-file! prof file-id)
        error   (:error out)]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (th/ex-of-code? error :invalid-op))
    (t/is (= (:revn before) (:revn after)))
    (t/is (= (page-objects before pid) (page-objects after pid)))))

(t/deftest set-image-fill-with-unknown-media-id-is-validation-error
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        add-out (apply-ops!
                 prof file-id
                 [{:op :add-rectangle :page-id pid :ref "box"
                   :x 0 :y 0 :width 50 :height 50}])
        box-id  (-> (result-by-ref add-out "box") :id)
        mid     (get-file! prof file-id)
        out     (apply-ops!
                 prof file-id
                 [{:op :set-image-fill :page-id pid :shape-id box-id
                   :media-id (uuid/next)}])
        after   (get-file! prof file-id)
        error   (:error out)]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (th/ex-of-code? error :invalid-op))
    (t/is (= (:revn mid) (:revn after)))
    (t/is (= (page-objects mid pid) (page-objects after pid)))))

;; --- PHASE 2 REVIEW FIXES

(t/deftest set-layout-grid-seeds-cells-and-auto-places-children
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-board :page-id pid :ref "card"
                   :x 0 :y 0 :width 300 :height 200}
                  {:op :set-layout :page-id pid :shape-id "card"
                   :layout "grid"
                   :attrs {:rows [{:type :fixed :value 100}
                                  {:type :fixed :value 100}]
                           :columns [{:type :fixed :value 100}
                                     {:type :fixed :value 100}]}}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "a"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "b"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "c"
                   :x 0 :y 0 :width 50 :height 50}])
        after    (get-file! prof file-id)
        card-id  (-> (result-by-ref out "card") :id)
        card     (get (page-objects after pid) card-id)
        a-id     (-> (result-by-ref out "a") :id)
        b-id     (-> (result-by-ref out "b") :id)
        c-id     (-> (result-by-ref out "c") :id)
        assigned (mapcat :shapes (vals (:layout-grid-cells card)))]

    (t/is (nil? (:error out)))
    (t/is (= 2 (count (:layout-grid-rows card))))
    (t/is (= 2 (count (:layout-grid-columns card))))
    (t/is (= 4 (count (:layout-grid-cells card))))
    (t/is (= #{a-id b-id c-id} (set assigned)))
    (t/is (every? #(some? (ctl/get-cell-by-shape-id card %)) [a-id b-id c-id]))))

(t/deftest set-layout-update-reconciles-grid-tracks
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out1    (apply-ops!
                 prof file-id
                 [{:op :add-board :page-id pid :ref "card"
                   :x 0 :y 0 :width 300 :height 200}
                  {:op :set-layout :page-id pid :shape-id "card"
                   :layout "grid"
                   :attrs {:rows [{:type :fixed :value 100}
                                  {:type :fixed :value 100}]
                           :columns [{:type :fixed :value 100}
                                     {:type :fixed :value 100}]}}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "a"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :set-grid-cell :page-id pid :shape-id "a"
                   :row 2 :column 2}])
        card-id (-> (result-by-ref out1 "card") :id)
        a-id    (-> (result-by-ref out1 "a") :id)
        mid1    (get-file! prof file-id)
        out2    (apply-ops!
                 prof file-id
                 [{:op :set-layout :page-id pid :shape-id card-id
                   :layout "grid"
                   :attrs {:rows [{:type :fixed :value 100}
                                  {:type :fixed :value 100}
                                  {:type :fixed :value 100}]}}])
        mid2    (get-file! prof file-id)
        card2   (get (page-objects mid2 pid) card-id)
        cell2   (ctl/get-cell-by-shape-id card2 a-id)
        out3    (apply-ops!
                 prof file-id
                 [{:op :set-layout :page-id pid :shape-id card-id
                   :layout "grid"
                   :attrs {:rows [{:type :fixed :value 100}
                                  {:type :fixed :value 100}]}}])
        after   (get-file! prof file-id)
        card3   (get (page-objects after pid) card-id)
        cell3   (ctl/get-cell-by-shape-id card3 a-id)]

    (t/is (nil? (:error out1)))
    (t/is (nil? (:error out2)))
    (t/is (nil? (:error out3)))
    (t/is (= 3 (count (:layout-grid-rows card2))))
    (t/is (= 6 (count (:layout-grid-cells card2))))
    (t/is (= {:row 2 :column 2} (select-keys cell2 [:row :column])))
    (t/is (= 2 (count (:layout-grid-rows card3))))
    (t/is (= 4 (count (:layout-grid-cells card3))))
    (t/is (= {:row 2 :column 2} (select-keys cell3 [:row :column])))
    (t/is (= (:id cell2) (:id cell3)))))

(t/deftest set-layout-rejects-invalid-grid-attrs
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        add-out (apply-ops!
                 prof file-id
                 [{:op :add-board :page-id pid :ref "card"
                   :x 0 :y 0 :width 300 :height 200}])
        card-id (-> (result-by-ref add-out "card") :id)
        mid     (get-file! prof file-id)
        cases   [[:flex {:rows [{:type :fixed :value 100}]}]
                 [:grid {:wrap "wrap"}]
                 [:grid {:flex-dir "row"}]
                 [:grid {:layout-grid-cells {}}]]]
    (doseq [[layout attrs] cases]
      (let [out   (apply-ops!
                   prof file-id
                   [{:op :set-layout :page-id pid :shape-id card-id
                     :layout layout :attrs attrs}])
            after (get-file! prof file-id)
            error (:error out)]
        (t/is (some? error))
        (t/is (th/ex-of-type? error :validation))
        (t/is (th/ex-of-code? error :invalid-op))
        (t/is (= (:revn mid) (:revn after)))
        (t/is (= (page-objects mid pid) (page-objects after pid)))))))

(t/deftest set-grid-cell-validates-bounds-spans-and-overlaps
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out1    (apply-ops!
                 prof file-id
                 [{:op :add-board :page-id pid :ref "card"
                   :x 0 :y 0 :width 300 :height 200}
                  {:op :set-layout :page-id pid :shape-id "card"
                   :layout "grid"
                   :attrs {:rows [{:type :fixed :value 100}
                                  {:type :fixed :value 100}]
                           :columns [{:type :fixed :value 100}
                                     {:type :fixed :value 100}]}}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "a"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "b"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :set-grid-cell :page-id pid :shape-id "a"
                   :row 1 :column 1}
                  {:op :set-grid-cell :page-id pid :shape-id "b"
                   :row 2 :column 1}])
        a-id    (-> (result-by-ref out1 "a") :id)
        b-id    (-> (result-by-ref out1 "b") :id)
        mid     (get-file! prof file-id)
        invalid [{:op :set-grid-cell :page-id pid :shape-id a-id
                  :row 3 :column 1}
                 {:op :set-grid-cell :page-id pid :shape-id b-id
                  :row 2 :column 1 :row-span 2}
                 {:op :set-grid-cell :page-id pid :shape-id a-id
                  :row 1 :column 1 :row-span 2}]
        res (mapv #(apply-ops! prof file-id [%]) invalid)
        _   (doseq [out res]
              (let [error (:error out)
                    after (get-file! prof file-id)]
                (t/is (= :validation (:type (ex-data error))))
                (t/is (= :invalid-op (:code (ex-data error))))
                (t/is (= (:revn mid) (:revn after)))))
        out2 (apply-ops!
              prof file-id
              [{:op :set-grid-cell :page-id pid :shape-id a-id
                :row 2 :column 2}])
        mid2 (get-file! prof file-id)
        out3 (apply-ops!
              prof file-id
              [{:op :set-grid-cell :page-id pid :shape-id b-id
                :row 2 :column 2}])
        after (get-file! prof file-id)]
    (t/is (nil? (:error out1)))
    (t/is (nil? (:error out2)))
    (t/is (some? (:error out3)))
    (t/is (= :validation (:type (ex-data (:error out3)))))
    (t/is (= :invalid-op (:code (ex-data (:error out3)))))
    (t/is (= (:revn mid2) (:revn after)))))

(t/deftest set-layout-grid-dir-change-reflows-auto-items
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out1    (apply-ops!
                 prof file-id
                 [{:op :add-board :page-id pid :ref "card"
                   :x 0 :y 0 :width 300 :height 200}
                  {:op :set-layout :page-id pid :shape-id "card"
                   :layout "grid"
                   :attrs {:rows [{:type :fixed :value 100}
                                  {:type :fixed :value 100}]
                           :columns [{:type :fixed :value 100}
                                     {:type :fixed :value 100}]}}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "a"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "b"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "c"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "d"
                   :x 0 :y 0 :width 50 :height 50}])
        card-id (-> (result-by-ref out1 "card") :id)
        mid     (get-file! prof file-id)
        card1   (get (page-objects mid pid) card-id)
        row-order (->> (vals (:layout-grid-cells card1))
                       (sort-by (juxt :row :column))
                       (mapcat :shapes)
                       vec)
        out2    (apply-ops!
                 prof file-id
                 [{:op :set-layout :page-id pid :shape-id card-id
                   :layout "grid"
                   :attrs {:dir "column"}}])
        after   (get-file! prof file-id)
        card2   (get (page-objects after pid) card-id)
        col-order (->> (vals (:layout-grid-cells card2))
                       (sort-by (juxt :column :row))
                       (mapcat :shapes)
                       vec)]
    (t/is (nil? (:error out1)))
    (t/is (nil? (:error out2)))
    (t/is (= #{1 2} (set (map :row (vals (:layout-grid-cells card1))))))
    (t/is (= 4 (count row-order)))
    (t/is (= row-order col-order))
    (t/is (= :column (:layout-grid-dir card2)))))

(t/deftest set-layout-reflow-resizes-ancestor-groups
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-board :page-id pid :ref "card"
                   :x 0 :y 0 :width 300 :height 200}
                  {:op :add-rectangle :page-id pid :ref "sibling"
                   :x 400 :y 0 :width 50 :height 50}
                  {:op :group :page-id pid :shape-ids ["card" "sibling"]
                   :ref "grp"}
                  {:op :set-layout :page-id pid :shape-id "card"
                   :layout "flex"
                   :attrs {:dir "row"
                           :horizontal-sizing "auto"
                           :vertical-sizing "auto"}}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "a"
                   :x 0 :y 0 :width 50 :height 50}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "b"
                   :x 0 :y 0 :width 50 :height 50}])
        after   (get-file! prof file-id)
        group-id (-> (result-by-ref out "grp") :id)
        group   (get (page-objects after pid) group-id)
        selrect (:selrect group)]
    (t/is (nil? (:error out)))
    (t/is (close-to? (:height selrect) 50))
    (t/is (close-to? (:width selrect) 450))))

(t/deftest apply-color-token-with-camel-case-property
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-token-set :name "core" :ref "core"}
                  {:op :add-token :set-id "core" :name "color.stroke"
                   :type :color :value "#00FF00"}
                  {:op :set-token-set-active :set-id "core" :active true}
                  {:op :add-rectangle :page-id pid :ref "rect"
                   :x 0 :y 0 :width 50 :height 50 :fills []}
                  {:op :apply-token :shape-id "rect"
                   :token-name "color.stroke"
                   :properties ["strokeColor"]}])
        after   (get-file! prof file-id)
        rect-id (-> (result-by-ref out "rect") :id)
        rect    (get (page-objects after pid) rect-id)]
    (t/is (nil? (:error out)))
    (t/is (= "#00FF00" (get-in rect [:strokes 0 :stroke-color])))
    (t/is (= "color.stroke" (get-in rect [:applied-tokens :stroke-color])))))

(t/deftest apply-color-token-preserves-other-fills
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        fills   [{:fill-color "#FF0000" :fill-opacity 1}
                 {:fill-color "#0000FF" :fill-opacity 1}]
        out     (apply-ops!
                 prof file-id
                 [{:op :add-token-set :name "core" :ref "core"}
                  {:op :add-token :set-id "core" :name "color.green"
                   :type :color :value "#00FF00"}
                  {:op :set-token-set-active :set-id "core" :active true}
                  {:op :add-rectangle :page-id pid :ref "rect"
                   :x 0 :y 0 :width 50 :height 50 :fills fills}
                  {:op :add-text :page-id pid :ref "title"
                   :x 0 :y 0 :width 200 :height 40 :text "Title"
                   :fills fills}
                  {:op :apply-token :shape-id "rect"
                   :token-name "color.green" :properties [:fill]}
                  {:op :apply-token :shape-id "title"
                   :token-name "color.green" :properties [:fill]}])
        after    (get-file! prof file-id)
        objects  (page-objects after pid)
        rect     (get objects (-> (result-by-ref out "rect") :id))
        title    (get objects (-> (result-by-ref out "title") :id))
        node     (->> (tree-seq map? :children (:content title))
                      (filter #(contains? % :text))
                      first)]
    (t/is (nil? (:error out)))
    (t/is (= 2 (count (:fills rect))))
    (t/is (= "#00FF00" (get-in rect [:fills 0 :fill-color])))
    (t/is (= "#0000FF" (get-in rect [:fills 1 :fill-color])))
    (t/is (= 2 (count (:fills node))))
    (t/is (= "#00FF00" (get-in node [:fills 0 :fill-color])))
    (t/is (= "#0000FF" (get-in node [:fills 1 :fill-color])))))

(t/deftest apply-typography-token-resolves-font-weight-style-and-line-height
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out     (apply-ops!
                 prof file-id
                 [{:op :add-token-set :name "core" :ref "core"}
                  {:op :add-token :set-id "core" :name "type.heading"
                   :type :typography
                   :value {:font-family "Inter" :font-size "24px"
                           :font-weight "bold italic" :line-height "150%"
                           :letter-spacing "0" :text-transform "none"}}
                  {:op :add-token :set-id "core" :name "type.body"
                   :type :typography
                   :value {:font-family "Inter" :font-size "24px"
                           :font-weight "regular" :line-height "24px"
                           :letter-spacing "0" :text-transform "none"}}
                  {:op :set-token-set-active :set-id "core" :active true}
                  {:op :add-text :page-id pid :ref "title"
                   :x 0 :y 0 :width 200 :height 40 :text "Title"}
                  {:op :add-text :page-id pid :ref "body"
                   :x 0 :y 50 :width 200 :height 40 :text "Body"}
                  {:op :apply-token :shape-id "title"
                   :token-name "type.heading" :properties [:typography]}
                  {:op :apply-token :shape-id "body"
                   :token-name "type.body" :properties [:typography]}])
        after    (get-file! prof file-id)
        objects  (page-objects after pid)
        title    (get objects (-> (result-by-ref out "title") :id))
        body     (get objects (-> (result-by-ref out "body") :id))
        title-node (->> (tree-seq map? :children (:content title))
                        (filter #(contains? % :text))
                        first)
        body-node  (->> (tree-seq map? :children (:content body))
                        (filter #(contains? % :text))
                        first)]
    (t/is (nil? (:error out)))
    (t/is (= "700" (:font-weight title-node)))
    (t/is (= "italic" (:font-style title-node)))
    (t/is (= "24" (:font-size title-node)))
    (t/is (close-to? (:line-height title-node) 1.5))
    (t/is (= "400" (:font-weight body-node)))
    (t/is (close-to? (:line-height body-node) 1.0))))

(t/deftest token-ops-reject-external-token-source
  (let [prof     (th/create-profile* 1 {:is-active true})
        file     (create-file! prof)
        file-id  (:id file)
        before   (get-file! prof file-id)
        pid      (page-id before)
        out1     (apply-ops!
                  prof file-id
                  [{:op :add-token-set :name "core" :ref "core"}
                   {:op :add-token :set-id "core" :name "color.primary"
                    :type :color :value "#FF0000"}
                   {:op :set-token-set-active :set-id "core" :active true}
                   {:op :add-rectangle :page-id pid :ref "rect"
                    :x 0 :y 0 :width 50 :height 50 :fills []}])
        set-id   (-> (result-by-ref out1 "core") :id)
        rect-id  (-> (result-by-ref out1 "rect") :id)
        mid      (get-file! prof file-id)
        _        (th/update-file!
                  :profile-id (:id prof)
                  :file-id file-id
                  :revn (:revn mid)
                  :changes [{:type :set-tokens-source
                             :file-id file-id
                             :library-id (uuid/next)}])
        sourced  (get-file! prof file-id)
        set-names (vec (sort (ctob/get-set-names
                              (get-in sourced [:data :tokens-lib]))))]
    (t/is (nil? (:error out1)))
    (t/is (some? (:tokens-source (:data sourced))))
    (doseq [op [{:op :add-token-set :name "extra"}
                {:op :set-token-set-active :set-id set-id :active false}
                {:op :apply-token :shape-id rect-id
                 :token-name "color.primary" :properties [:fill]}]]
      (let [out   (apply-ops! prof file-id [op])
            after (get-file! prof file-id)
            error (:error out)]
        (t/is (some? error))
        (t/is (th/ex-of-type? error :validation))
        (t/is (th/ex-of-code? error :invalid-op))
        (t/is (re-find #"(?i)source" (str (:hint (ex-data error)))))
        (t/is (= (:revn sourced) (:revn after)))
        (t/is (= (:tokens-source (:data sourced))
                 (:tokens-source (:data after))))
        (t/is (= set-names
                 (vec (sort (ctob/get-set-names
                             (get-in after [:data :tokens-lib]))))))))))

(t/deftest group-rejects-shapes-inside-component-copy
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out1    (apply-ops!
                 prof file-id
                 [{:op :add-page :name "Second" :ref "p2"}
                  {:op :add-board :page-id pid :ref "card"
                   :x 0 :y 0 :width 300 :height 200 :name "Card"}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "a"
                   :x 10 :y 10 :width 20 :height 20}
                  {:op :add-rectangle :page-id pid :parent-id "card" :ref "b"
                   :x 40 :y 10 :width 20 :height 20}
                  {:op :create-component :page-id pid :shape-ids ["card"]
                   :name "Button" :ref "comp"}
                  {:op :instantiate-component :page-id "p2"
                   :component-id "comp" :x 0 :y 0 :ref "inst"}])
        p2-id   (-> (result-by-ref out1 "p2") :id)
        inst-id (-> (result-by-ref out1 "inst") :id)
        mid     (get-file! prof file-id)
        inst    (get (page-objects mid p2-id) inst-id)
        child-ids (:shapes inst)
        out2    (apply-ops!
                 prof file-id
                 [{:op :group :page-id p2-id :shape-ids (mapv str child-ids)}])
        after   (get-file! prof file-id)
        error   (:error out2)]
    (t/is (nil? (:error out1)))
    (t/is (seq child-ids))
    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (th/ex-of-code? error :invalid-op))
    (t/is (= (:revn mid) (:revn after)))
    (t/is (= (page-objects mid p2-id) (page-objects after p2-id)))))

(t/deftest group-rejects-shapes-with-different-parents
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out1    (apply-ops!
                 prof file-id
                 [{:op :add-board :page-id pid :ref "b1"
                   :x 0 :y 0 :width 100 :height 100}
                  {:op :add-board :page-id pid :ref "b2"
                   :x 200 :y 0 :width 100 :height 100}
                  {:op :add-rectangle :page-id pid :parent-id "b1" :ref "a"
                   :x 0 :y 0 :width 20 :height 20}
                  {:op :add-rectangle :page-id pid :parent-id "b2" :ref "b"
                   :x 0 :y 0 :width 20 :height 20}])
        a-id    (-> (result-by-ref out1 "a") :id)
        b-id    (-> (result-by-ref out1 "b") :id)
        mid     (get-file! prof file-id)
        out2    (apply-ops!
                 prof file-id
                 [{:op :group :page-id pid :shape-ids [a-id b-id]}])
        after   (get-file! prof file-id)
        error   (:error out2)]
    (t/is (nil? (:error out1)))
    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (th/ex-of-code? error :invalid-op))
    (t/is (= (:revn mid) (:revn after)))
    (t/is (= (page-objects mid pid) (page-objects after pid)))))

(t/deftest ungroup-rejects-instance-heads
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out1    (apply-ops!
                 prof file-id
                 (concat
                  [{:op :add-page :name "Second" :ref "p2"}]
                  (create-component-ops pid)
                  [{:op :instantiate-component :page-id "p2"
                    :component-id "comp" :x 200 :y 200 :ref "inst"}]))
        p2-id   (-> (result-by-ref out1 "p2") :id)
        inst-id (-> (result-by-ref out1 "inst") :id)
        main-id (-> (result-by-ref out1 "card") :id)
        mid     (get-file! prof file-id)]
    (t/is (nil? (:error out1)))
    (doseq [shape-id [inst-id main-id]]
      (let [out   (apply-ops!
                   prof file-id
                   [{:op :ungroup :page-id (if (= shape-id inst-id) p2-id pid)
                     :shape-id shape-id}])
            after (get-file! prof file-id)
            error (:error out)]
        (t/is (some? error))
        (t/is (th/ex-of-type? error :validation))
        (t/is (th/ex-of-code? error :invalid-op))
        (t/is (= (:revn mid) (:revn after)))))))

(t/deftest ungroup-rejects-variant-containers
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out1    (apply-ops!
                 prof file-id
                 [{:op :add-board :page-id pid :ref "variant"
                   :x 0 :y 0 :width 200 :height 100}])
        variant-id (-> (result-by-ref out1 "variant") :id)
        mid     (get-file! prof file-id)
        _       (th/update-file!
                 :profile-id (:id prof)
                 :file-id file-id
                 :revn (:revn mid)
                 :changes [{:type :mod-obj
                            :page-id pid
                            :id variant-id
                            :operations [{:type :set
                                          :attr :is-variant-container
                                          :val true}]}])
        marked  (get-file! prof file-id)
        out2    (apply-ops!
                 prof file-id
                 [{:op :ungroup :page-id pid :shape-id variant-id}])
        after   (get-file! prof file-id)
        error   (:error out2)]
    (t/is (nil? (:error out1)))
    (t/is (true? (:is-variant-container
                  (get (page-objects marked pid) variant-id))))
    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))
    (t/is (th/ex-of-code? error :invalid-op))
    (t/is (= (:revn marked) (:revn after)))
    (t/is (= (page-objects marked pid) (page-objects after pid)))))

(t/deftest delete-component-refreshes-state-for-follow-up-ops
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        before  (get-file! prof file-id)
        pid     (page-id before)
        out1    (apply-ops! prof file-id (create-component-ops pid))
        comp-id (-> (result-by-ref out1 "comp") :id)
        out2    (apply-ops!
                 prof file-id
                 [{:op :delete-component :component-id comp-id}
                  {:op :add-rectangle :page-id pid :ref "after"
                   :x 0 :y 0 :width 20 :height 20}])
        after   (get-file! prof file-id)
        after-id (-> (result-by-ref out2 "after") :id)
        comp    (get-in after [:data :components comp-id])]
    (t/is (nil? (:error out1)))
    (t/is (nil? (:error out2)))
    (t/is (or (nil? comp) (true? (:deleted comp))))
    (t/is (some? (get (page-objects after pid) after-id)))))
