;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns backend-tests.mcp-codegen-test
  (:require
   [app.common.uuid :as uuid]
   [app.mcp.codegen :as codegen]
   [clojure.string :as str]
   [clojure.test :as t]))

(defn- objects
  [& shapes]
  (into {} (map (juxt :id identity)) shapes))

(defn- rect
  [id parent-id]
  {:id id
   :name "Box"
   :type :rect
   :parent-id parent-id
   :frame-id parent-id
   :x 10
   :y 10
   :width 100
   :height 50
   :selrect {:x 10 :y 10 :width 100 :height 50}
   :r1 8 :r2 8 :r3 8 :r4 8
   :fills [{:fill-color "#FF0000" :fill-opacity 1}]})

(defn- text-shape
  [id parent-id text]
  {:id id
   :name "Heading"
   :type :text
   :parent-id parent-id
   :frame-id parent-id
   :x 10
   :y 70
   :width 150
   :height 20
   :selrect {:x 10 :y 70 :width 150 :height 20}
   :grow-type :fixed
   :content
   {:type "root"
    :children
    [{:type "paragraph-set"
      :children
      [{:type "paragraph"
        :children
        [{:text text
          :font-size "18"
          :font-family "Inter & \"Sans\""
          :font-weight "400"
          :fills [{:fill-color "#000000" :fill-opacity 1}]}]}]}]}})

(defn- board
  [id child-ids & {:as extra}]
  (merge
   {:id id
    :name "Board"
    :type :frame
    :parent-id uuid/zero
    :frame-id id
    :x 0
    :y 0
    :width 200
    :height 100
    :selrect {:x 0 :y 0 :width 200 :height 100}
    :fills [{:fill-color "#112233" :fill-opacity 1}]
    :shapes child-ids}
   extra))

(t/deftest css-for-board-with-rect-and-text
  (let [bid (uuid/next)
        rid (uuid/next)
        tid (uuid/next)
        objs (objects (board bid [rid tid])
                      (rect rid bid)
                      (text-shape tid bid "Hello & <world>"))
        out  (codegen/generate-code objs [bid] :css {})]
    (t/is (str/includes? out "width: 200px"))
    (t/is (str/includes? out "height: 100px"))
    (t/is (str/includes? out "background-color: #112233"))
    (t/is (str/includes? out "#FF0000"))
    (t/is (str/includes? out "border-radius"))
    (t/is (str/includes? out "font-size: 18px"))))

(t/deftest html-escapes-text-and-names
  (let [bid (uuid/next)
        rid (uuid/next)
        tid (uuid/next)
        objs (objects (board bid [rid tid])
                      (rect rid bid)
                      (text-shape tid bid "Hello & <world>"))
        out  (codegen/generate-code objs [bid] :html {})]
    (t/is (str/includes? out "Hello &amp; &lt;world&gt;"))
    (t/is (not (str/includes? out "Hello & <world>")))
    (t/is (< (str/index-of out "data-name=\"Board\"")
             (str/index-of out "data-name=\"Box\"")))
    (t/is (< (str/index-of out "data-name=\"Box\"")
             (str/index-of out "data-name=\"Heading\""))))

  (let [bid (uuid/next)
        tid (uuid/next)
        evil "{<script>alert(1)</script>}"
        objs (objects (board bid [tid] :name evil)
                      (text-shape tid bid evil))
        out  (codegen/generate-code objs [bid] :html {})]
    (t/is (not (str/includes? (str/lower-case out) "<script")))
    (t/is (str/includes? out "&lt;script&gt;"))))

(t/deftest svg-contains-escaped-text-and-shapes
  (let [bid (uuid/next)
        rid (uuid/next)
        tid (uuid/next)
        objs (objects (board bid [rid tid])
                      (rect rid bid)
                      (text-shape tid bid "Hello & <world>")
                      (assoc (rect rid bid) :name "Box \"One\""))
        out  (codegen/generate-code objs [bid] :svg {})]
    (t/is (str/starts-with? out "<svg"))
    (t/is (str/includes? out "<rect"))
    (t/is (str/includes? out "width=\"100\""))
    (t/is (str/includes? out "height=\"50\""))
    (t/is (re-find #"x=\"[^\"]+\"" out))
    (t/is (re-find #"y=\"[^\"]+\"" out))
    (t/is (str/includes? out "<text"))
    (t/is (str/includes? out "Hello &amp; &lt;world&gt;"))
    (t/is (str/includes? out "font-family=\"Inter &amp; &quot;Sans&quot;\""))
    (t/is (str/includes? out "Box &quot;One&quot;"))))

(t/deftest text-colour-comes-from-node-fills-in-css-and-svg
  (let [bid   (uuid/next)
        tid   (uuid/next)
        shape (assoc-in (text-shape tid bid "Coloured")
                        [:content :children 0 :children 0 :children 0 :fills]
                        [{:fill-color "#00FF00" :fill-opacity 1 :hidden true}
                         {:fill-color "#0000FF" :fill-opacity 1}])
        objs  (objects (board bid [tid]) shape)
        css   (codegen/generate-code objs [bid] :css {})
        svg   (codegen/generate-code objs [bid] :svg {})]
    (t/is (str/includes? css "color: #0000FF;"))
    (t/is (not (str/includes? css "#00FF00")))
    (t/is (str/includes? svg "fill=\"#0000FF\""))
    (t/is (not (str/includes? svg "fill=\"#00FF00\"")))))

(t/deftest text-colour-falls-back-to-legacy-fill-color
  (let [bid   (uuid/next)
        tid   (uuid/next)
        shape (-> (text-shape tid bid "Legacy")
                  (assoc-in [:content :children 0 :children 0 :children 0 :fill-color] "#ABCDEF")
                  (update-in [:content :children 0 :children 0 :children 0] dissoc :fills))
        objs  (objects (board bid [tid]) shape)
        css   (codegen/generate-code objs [bid] :css {})
        svg   (codegen/generate-code objs [bid] :svg {})]
    (t/is (str/includes? css "color: #ABCDEF;"))
    (t/is (str/includes? svg "fill=\"#ABCDEF\""))))

(t/deftest css-sanitizes-comments-backslashes-quotes-and-control-chars
  (let [bid   (uuid/next)
        tid   (uuid/next)
        shape (assoc-in (text-shape tid bid "Sanitise")
                        [:content :children 0 :children 0 :children 0 :font-family]
                        "A/*B*/C\\D\"E;{F}<G>\nH")
        objs  (objects (board bid [tid]) shape)
        css   (codegen/generate-code objs [bid] :css {})]
    (t/is (str/includes? css "font-family: ABCDEFGH;"))
    (t/is (not (str/includes? css "/*")))
    (t/is (not (str/includes? css "*/")))
    (t/is (not (str/includes? css "\\")))
    (t/is (= (count (re-seq #"\{" css))
             (count (re-seq #"\}" css))))))

(t/deftest empty-selection-returns-empty-string
  (doseq [fmt [:css :html :svg]]
    (t/is (= "" (codegen/generate-code {} [] fmt {})))))

(t/deftest unknown-shape-type-does-not-throw
  (let [wid (uuid/next)
        objs (objects {:id wid
                       :name "Weird"
                       :type :weird
                       :x 1
                       :y 2
                       :width 30
                       :height 40
                       :selrect {:x 1 :y 2 :width 30 :height 40}})]
    (doseq [fmt [:css :html :svg]]
      (let [out (codegen/generate-code objs [wid] fmt {})]
        (t/is (string? out))
        (t/is (str/includes? (str/lower-case out) "weird"))))))
