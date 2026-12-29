;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns app.mcp.codegen
  (:require
   [app.common.code-gen.common :as cgc]
   [app.common.code-gen.style-css :as css]
   [app.common.files.helpers :as cfh]
   [app.common.types.text :as txt]
   [clojure.string :as str]))

;; --- Escaping helpers

(defn html-escape
  "Escape a value for inclusion in HTML/SVG text or attribute values."
  [value]
  (-> (str (or value ""))
      (str/replace "&" "&amp;")
      (str/replace "<" "&lt;")
      (str/replace ">" "&gt;")
      (str/replace "\"" "&quot;")
      (str/replace "'" "&#39;")))

(defn css-ident
  "Convert a string into a safe CSS identifier fragment."
  [value]
  (let [s (-> (str (or value ""))
              (str/replace #"[^a-zA-Z0-9_-]+" "-")
              (str/replace #"^-+|-+$" ""))
        s (if (str/blank? s) "shape" s)]
    (if (re-matches #"^\d.*" s)
      (str "s-" s)
      s)))

;; --- Shape tree helpers

(defn- resolve-shape
  [objects shape-or-id]
  (cond
    (map? shape-or-id) shape-or-id
    (some? shape-or-id) (or (get objects shape-or-id)
                            (when (string? shape-or-id)
                              (some (fn [[k v]]
                                      (when (= (str k) shape-or-id) v))
                                    objects)))
    :else nil))

(defn- resolve-roots
  [objects shapes]
  (->> shapes
       (keep #(resolve-shape objects %))
       vec))

(defn- shape-children
  [objects shape]
  (->> (:shapes shape)
       (keep #(resolve-shape objects %))))

(defn- walk-shapes
  [objects shape]
  (cons shape (mapcat #(walk-shapes objects %) (shape-children objects shape))))

(defn- collect-shapes
  [objects shapes]
  (->> (resolve-roots objects shapes)
       (mapcat #(walk-shapes objects %))
       vec))

(defn- shape-bounds
  [shape]
  (let [selrect (:selrect shape)]
    {:x      (or (:x shape) (:x selrect) 0)
     :y      (or (:y shape) (:y selrect) 0)
     :width  (or (:width shape) (:width selrect) 0)
     :height (or (:height shape) (:height selrect) 0)}))

(defn- parent-shape
  [objects root-ids shape]
  (when-not (contains? root-ids (:id shape))
    (let [parent (get objects (:parent-id shape))]
      (when (and parent (not= (:id parent) (:id shape)))
        parent))))

(defn- relative-position
  [shape parent]
  (let [{:keys [x y]} (shape-bounds shape)
        {:keys [px py]}
        (if parent
          (let [{px :x py :y} (shape-bounds parent)]
            {:px px :py py})
          {:px 0 :py 0})]
    [(- x px) (- y py)]))

(defn- fmt-num
  [value]
  (let [d (double (if (number? value) value 0))]
    (if (== d (Math/floor d))
      (str (long d))
      (str (/ (Math/round (* d 100.0)) 100.0)))))

;; --- Selectors

(defn- common-shape-selector
  [shape]
  (when (and (seq (:name shape))
             (>= (count (str (:id shape))) 36))
    (try
      (let [selector (cgc/shape->selector shape)]
        (when-not (str/blank? selector)
          selector))
      (catch Throwable _ nil))))

(defn- shape-selector-base
  [shape idx]
  (or (common-shape-selector shape)
      (let [name (or (:name shape)
                     (some-> (:type shape) name)
                     "shape")
            id   (str (or (:id shape) idx))
            suffix (if (>= (count id) 6)
                     (subs id (- (count id) 6))
                     id)]
        (str (css-ident name) "-" (css-ident suffix)))))

(defn- build-selectors
  "Build a deterministic, unique selector for every shape in tree order."
  [shapes]
  (loop [shapes shapes
         idx 0
         selectors {}
         used #{}]
    (if-let [shape (first shapes)]
      (let [base (shape-selector-base shape idx)
            selector (loop [n 1 candidate base]
                       (if (contains? used candidate)
                         (recur (inc n) (str base "-" n))
                         candidate))]
        (recur (rest shapes)
               (inc idx)
               (assoc selectors (:id shape) selector)
               (conj used selector)))
      selectors)))

(defn- selector-of
  [selectors shape]
  (or (get selectors (:id shape))
      (shape-selector-base shape 0)))

;; --- Text helpers

(defn- shape-text
  [shape]
  (let [content (:content shape)]
    (cond
      (map? content) (txt/content->text content)
      (string? content) content
      (string? (:characters shape)) (:characters shape)
      (string? (:text shape)) (:text shape)
      :else "")))

(defn- shape-path-d
  [shape]
  (let [content (:content shape)]
    (cond
      (string? (:d shape)) (:d shape)
      (and (map? content) (string? (:d content))) (:d content)
      (and (map? content) (string? (:content content))) (:content content)
      (string? content) content
      (string? (get-in shape [:svg-attrs :d])) (get-in shape [:svg-attrs :d])
      :else nil)))

;; --- CSS

(def ^:private css-property-order
  [:position :left :top :width :height
   :background-color :color
   :border :border-radius :box-shadow
   :font-size :font-family :font-weight :text-align :line-height
   :display :flex-direction :align-items :justify-content
   :opacity :gap :padding])

(defn- geometry-css-declarations
  [shape parent]
  (let [{:keys [width height]} (shape-bounds shape)
        [left top] (relative-position shape parent)]
    {:position "absolute"
     :left (str (fmt-num left) "px")
     :top (str (fmt-num top) "px")
     :width (str (fmt-num width) "px")
     :height (str (fmt-num height) "px")}))

(defn- ordered-declarations
  [declarations]
  (let [known (set css-property-order)
        keys  (concat (filter #(contains? declarations %) css-property-order)
                      (sort (remove known (keys declarations))))]
    (map (fn [k] [k (get declarations k)]) keys)))

(defn- strip-css-unsafe
  [value]
  (-> (->> (str value)
           (remove #(let [code (int %)]
                      (or (< code 0x20) (= code 0x7f))))
           (apply str))
      (str/replace "/*" "")
      (str/replace "*/" "")
      (str/replace "\\" "")
      (str/replace "\"" "")
      (str/replace "'" "")
      (str/replace #"[;{}<>]" "")))

(defn- sanitize-css-value
  [value]
  (loop [current (str value)]
    (let [cleaned (strip-css-unsafe current)]
      (if (= current cleaned)
        cleaned
        (recur cleaned)))))

(defn- format-css-declaration
  [[property value]]
  (str "  " (name property) ": " (sanitize-css-value value) ";"))

(defn- shape-css-rule
  [selector declarations]
  (str "." selector " {\n"
       (str/join "\n" (map format-css-declaration (ordered-declarations declarations)))
       "\n}"))

(defn generate-css
  "Generate CSS rules for the given root shapes and their descendants."
  ([objects shapes]
   (generate-css objects shapes {}))
  ([objects shapes opts]
   (let [roots (resolve-roots objects shapes)]
     (if (empty? roots)
       ""
       (let [all       (collect-shapes objects shapes)
             selectors (build-selectors all)
             root-ids  (into #{} (map :id) roots)
             rules     (->> all
                            (map (fn [shape]
                                   (let [parent (parent-shape objects root-ids shape)
                                         declarations
                                         (merge (geometry-css-declarations shape parent)
                                                (css/shape->css-declarations shape))]
                                     (shape-css-rule (selector-of selectors shape)
                                                     declarations))))
                            (str/join "\n\n"))]
         (if (:with-prelude? opts)
           (str css/prelude rules)
           rules))))))

;; --- HTML

(defn- html-style
  [shape parent]
  (let [{:keys [width height]} (shape-bounds shape)
        [left top] (relative-position shape parent)]
    (str "position: absolute; left: " (fmt-num left) "px; top: " (fmt-num top)
         "px; width: " (fmt-num width) "px; height: " (fmt-num height) "px;"
         (when (:hidden shape) " display: none;"))))

(defn- render-html-shape
  [objects selectors root-ids shape parent level]
  (let [indent   (apply str (repeat level "  "))
        selector (html-escape (selector-of selectors shape))
        name     (html-escape (or (:name shape) ""))
        style    (html-style shape parent)
        children (shape-children objects shape)
        content  (cond
                   (and (empty? children) (cfh/text-shape? shape))
                   (str "\n" indent "  " (html-escape (shape-text shape)) "\n" indent)

                   (seq children)
                   (str "\n"
                        (str/join "\n"
                                  (map #(render-html-shape objects selectors root-ids
                                                           % shape (inc level))
                                       children))
                        "\n" indent)

                   :else
                   "")]
    (str indent "<div class=\"" selector "\" data-name=\"" name
         "\" style=\"" style "\">" content "</div>")))

(defn generate-html
  "Generate nested, escaped HTML markup for the given root shapes."
  ([objects shapes]
   (generate-html objects shapes {}))
  ([objects shapes _opts]
   (let [roots (resolve-roots objects shapes)]
     (if (empty? roots)
       ""
       (let [all       (collect-shapes objects shapes)
             selectors (build-selectors all)
             root-ids  (into #{} (map :id) roots)]
         (str/join "\n"
                   (map #(render-html-shape objects selectors root-ids % nil 0)
                        roots)))))))

;; --- SVG

(defn- svg-fill
  [shape]
  (or (css/shape-fill-color shape) "none"))

(defn- svg-stroke-attrs
  [shape]
  (if-let [stroke (first (remove :hidden (:strokes shape)))]
    (if (and (not= :none (:stroke-style stroke)) (:stroke-color stroke))
      (str " stroke=\"" (html-escape (:stroke-color stroke))
           "\" stroke-width=\"" (fmt-num (or (:stroke-width stroke) 1)) "\"")
      "")
    ""))

(defn- svg-radius
  [shape]
  (let [candidates [(:rx shape) (:r1 shape) (:border-radius shape)]]
    (some (fn [v] (when (and (number? v) (pos? v)) v)) candidates)))

(defn- svg-text-attrs
  [shape]
  (let [decls       (css/text->css-declarations shape)
        font-family (or (:font-family decls) "sans-serif")
        font-size   (or (:font-size decls) "16px")
        fill        (or (:color decls) (css/shape-fill-color shape) "#000000")]
    (str " font-family=\"" (html-escape font-family) "\""
         " font-size=\"" (html-escape font-size) "\""
         " fill=\"" (html-escape fill) "\"")))

(defn- svg-rect-markup
  [shape x y]
  (let [{:keys [width height]} (shape-bounds shape)
        radius (svg-radius shape)]
    (str "<rect x=\"" (fmt-num x)
         "\" y=\"" (fmt-num y)
         "\" width=\"" (fmt-num width)
         "\" height=\"" (fmt-num height) "\""
         (when radius
           (str " rx=\"" (fmt-num radius) "\" ry=\"" (fmt-num radius) "\""))
         " fill=\"" (html-escape (svg-fill shape)) "\""
         (svg-stroke-attrs shape)
         " data-name=\"" (html-escape (or (:name shape) "")) "\"/>")))

(declare render-svg-shape)

(defn- svg-group-markup
  [objects selectors shape base level {:keys [extra-attrs]}]
  (let [{:keys [x y]} (shape-bounds shape)
        rel-x (- x (:x base))
        rel-y (- y (:y base))
        children (shape-children objects shape)
        attrs (str " transform=\"translate(" (fmt-num rel-x) "," (fmt-num rel-y) ")\""
                   (or extra-attrs "")
                   " data-name=\"" (html-escape (or (:name shape) "")) "\"")]
    (if (seq children)
      (str "<g" attrs ">\n"
           (str/join "\n"
                     (map #(render-svg-shape objects selectors % {:x x :y y} (inc level))
                          children))
           "\n</g>")
      (str "<g" attrs "/>"))))

(defn- render-svg-shape
  [objects selectors shape base level]
  (let [{:keys [x y width height]} (shape-bounds shape)
        rel-x (- x (:x base))
        rel-y (- y (:y base))
        type  (keyword (:type shape))]
    (case type
      (:frame :group :component)
      (svg-group-markup objects selectors shape base level {})

      :rect
      (svg-rect-markup shape rel-x rel-y)

      :circle
      (str "<ellipse cx=\"" (fmt-num (+ rel-x (/ width 2.0)))
           "\" cy=\"" (fmt-num (+ rel-y (/ height 2.0)))
           "\" rx=\"" (fmt-num (/ width 2.0))
           "\" ry=\"" (fmt-num (/ height 2.0)) "\""
           " fill=\"" (html-escape (svg-fill shape)) "\""
           (svg-stroke-attrs shape)
           " data-name=\"" (html-escape (or (:name shape) "")) "\"/>")

      :text
      (str "<text x=\"" (fmt-num rel-x)
           "\" y=\"" (fmt-num rel-y) "\""
           (svg-text-attrs shape)
           " data-name=\"" (html-escape (or (:name shape) "")) "\">"
           (html-escape (shape-text shape))
           "</text>")

      :path
      (if-let [d (shape-path-d shape)]
        (str "<path d=\"" (html-escape d) "\""
             " fill=\"" (html-escape (svg-fill shape)) "\""
             (svg-stroke-attrs shape)
             " data-name=\"" (html-escape (or (:name shape) "")) "\"/>")
        (svg-rect-markup shape rel-x rel-y))

      :bool
      (if (seq (shape-children objects shape))
        (svg-group-markup objects selectors shape base level {})
        (svg-rect-markup shape rel-x rel-y))

      ;; Unknown shape types render a positioned group with the shape name.
      (svg-group-markup objects selectors shape base level {}))))

(defn generate-svg
  "Generate a self-contained SVG document for the given root shapes."
  ([objects shapes]
   (generate-svg objects shapes {}))
  ([objects shapes _opts]
   (let [roots (resolve-roots objects shapes)]
     (if (empty? roots)
       ""
       (let [all       (collect-shapes objects shapes)
             selectors (build-selectors all)
             bounds    (map shape-bounds roots)
             min-x     (apply min (map :x bounds))
             min-y     (apply min (map :y bounds))
             max-x     (apply max (map #(+ (:x %) (:width %)) bounds))
             max-y     (apply max (map #(+ (:y %) (:height %)) bounds))
             width     (- max-x min-x)
             height    (- max-y min-y)
             base      {:x min-x :y min-y}]
         (str "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"" (fmt-num width)
              "\" height=\"" (fmt-num height)
              "\" viewBox=\"0 0 " (fmt-num width) " " (fmt-num height) "\">\n"
              (str/join "\n" (map #(render-svg-shape objects selectors % base 0) roots))
              "\n</svg>"))))))

;; --- Entry point

(defn generate-code
  "Generate code for the given root shapes in `:css`, `:html` or `:svg` format."
  ([objects shapes format]
   (generate-code objects shapes format {}))
  ([objects shapes format opts]
   (let [format (keyword format)]
     (case format
       :css  (generate-css objects shapes opts)
       :html (generate-html objects shapes opts)
       :svg  (generate-svg objects shapes opts)
       (throw (ex-info "Unsupported code generation format"
                       {:type :validation
                        :code :invalid-format
                        :hint (str "Unsupported format: " (name format))}))))))
