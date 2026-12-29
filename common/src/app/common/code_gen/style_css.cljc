;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns app.common.code-gen.style-css
  (:require
   [app.common.code-gen.common :as cgc]
   [app.common.code-gen.style-css-formats :refer [format-value format-shadow->css]]
   [app.common.code-gen.style-css-values :refer [get-value]]
   [app.common.data :as d]
   [app.common.data.macros :as dm]
   [app.common.files.helpers :as cfh]
   [app.common.geom.matrix :as gmt]
   [app.common.geom.shapes.bounds :as gsb]
   [app.common.geom.shapes.points :as gpo]
   [app.common.types.shape.layout :as ctl]
   [app.common.types.text :as types.text]
   [cuerdas.core :as str]))

;;
;; Common styles to display always. Will be attached as a prelude to the generated CSS
;;
(def prelude "
html, body {
  margin: 0;
  min-height: 100%;
  min-width: 100%;
  padding: 0;
}

body {
  display: flex;
  flex-direction: column;
  align-items: center;
  width: 100vw;
  min-height: 100vh;
}

* {
  box-sizing: border-box;
}

.text-node { background-clip: text !important; -webkit-background-clip: text !important; }

")

(def shape-wrapper-css-properties
  #{:flex-shrink
    :margin-block-start
    :margin-block-end
    :margin-inline-start
    :margin-inline-end
    :max-height
    :min-height
    :max-width
    :min-width
    :align-self
    :justify-self
    :grid-column
    :grid-row
    :z-index
    :top
    :left
    :position})

(def shape-css-properties
  [:position
   :left
   :top
   :width
   :height
   :transform
   :background
   :border
   :border-block-start-width
   :border-inline-end-width
   :border-block-end-width
   :border-inline-start-width
   :border-start-start-radius
   :border-start-end-radius
   :border-end-start-radius
   :border-end-end-radius
   :box-shadow
   :filter
   :backdrop-filter
   :opacity
   :overflow
   :blend-mode

   ;; Flex/grid related properties
   :display
   :align-items
   :align-content
   :justify-items
   :justify-content
   :gap
   :column-gap
   :row-gap
   :padding-inline-start
   :padding-inline-end
   :padding-block-start
   :padding-block-end
   :z-index

   ;; Flex related properties
   :flex-direction
   :flex-wrap
   :flex
   :flex-grow

   ;; Grid related properties
   :grid-template-rows
   :grid-template-columns
   :grid-template-areas
   :grid-auto-flow

   ;; Flex/grid self properties
   :flex-shrink
   :margin-block-start
   :margin-block-end
   :margin-inline-start
   :margin-inline-end
   :max-height
   :max-block-size
   :min-height
   :min-block-size
   :max-width
   :max-inline-size
   :min-width
   :min-inline-size
   :align-self
   :justify-self

   ;; Grid cell properties
   :grid-column
   :grid-row
   :grid-area])

(defn shape->css-property
  [shape objects property options]
  (when-let [value (get-value property shape objects options)]
    [property value]))

(defn shape->wrapper-css-properties
  [shape objects]
  (when (and (ctl/any-layout-immediate-child? objects shape)
             (not (gmt/unit? (:transform shape))))
    (let [parent (get objects (:parent-id shape))
          bounds (gpo/parent-coords-bounds (:points shape) (:points parent))
          width  (gpo/width-points bounds)
          height (gpo/height-points bounds)]
      (cond-> [[:width width]
               [:height height]]

        (or (not (ctl/any-layout-immediate-child? objects shape))
            (not (ctl/position-absolute? shape)))
        (conj [:position "relative"])))))

(defn shape->wrapper-child-css-properties
  [shape objects]
  (when (and (ctl/any-layout-immediate-child? objects shape) (not (gmt/unit? (:transform shape))))
    [[:position "absolute"]
     [:left "50%"]
     [:top "50%"]]))

(defn shape->svg-props
  [shape objects]
  (let [bounds (gsb/get-object-bounds objects shape)]
    [[:position "absolute"]
     [:top 0]
     [:left 0]
     [:transform (dm/fmt "translate(%,%)"
                         (dm/str (- (:x bounds) (-> shape :selrect :x)) "px")
                         (dm/str (- (:y bounds) (-> shape :selrect :y)) "px"))]]))

(defn shape->css-properties
  "Given a shape extract the CSS properties in the format of list [property value]"
  [shape objects properties options]
  (->> properties
       (keep (fn [property]
               (when-let [value (get-value property shape objects options)]
                 [property value])))))

(defn format-css-value
  ([[property value] options]
   (format-css-value property value options))

  ([property value options]
   (when (some? value)
     (format-value property value options))))

(defn format-css-property
  "Format a single CSS property in the format 'property: value;'."
  [[property value] options]
  (when (some? value)
    (let [formatted-value (format-css-value property value options)
          ;; If the property is blend-mode, we should use a different property name.
          property-name (if (= property :blend-mode)
                          (dm/str "mix-" (d/name property))
                          (d/name property))]
      (dm/fmt "%: %;" property-name formatted-value))))

(defn format-css-properties
  "Format a list of [property value] into a list of css properties in the format 'property: value;'"
  [properties options]
  (when properties
    (->> properties
         (map #(dm/str "  " (format-css-property % options)))
         (str/join "\n"))))

(defn get-shape-properties-css
  ([objects shape properties]
   (get-shape-properties-css objects shape properties nil))

  ([objects shape properties options]
   (-> shape
       (shape->css-properties objects properties options)
       (format-css-properties options))))

(defn- default-generate-text-css
  [_shape]
  nil)

(defn get-shape-css-selector
  ([objects shape]
   (get-shape-css-selector shape objects nil))

  ([shape objects options]
   (when (and (some? shape) (some? (:selrect shape)))
     (let [selector (cgc/shape->selector shape)

           wrapper? (cgc/has-wrapper? objects shape)
           svg?     (cgc/svg-markup? shape)

           css-properties
           (if wrapper?
             (filter (complement shape-wrapper-css-properties) shape-css-properties)
             shape-css-properties)

           properties
           (-> shape
               (shape->css-properties objects css-properties options)
               (format-css-properties options))

           wrapper-properties
           (when wrapper?
             (-> (d/concat-vec
                  (shape->css-properties shape objects shape-wrapper-css-properties options)
                  (shape->wrapper-css-properties shape objects))
                 (format-css-properties options)))

           wrapper-child-properties
           (when wrapper?
             (-> shape
                 (shape->wrapper-child-css-properties objects)
                 (format-css-properties options)))

           svg-child-props
           (when svg?
             (-> shape
                 (shape->svg-props objects)
                 (format-css-properties options)))

           text-css-fn (or (:generate-text-css options) default-generate-text-css)]

       (str/join
        "\n"
        (filter some? [(str/fmt "/* %s */" (:name shape))
                       (when wrapper? (str/fmt ".%s-wrapper {\n%s\n}" selector wrapper-properties))
                       (when wrapper? (str/fmt ".%s-wrapper > * {\n%s\n}" selector wrapper-child-properties))
                       (when svg?     (str/fmt ".%s > svg {\n%s\n}" selector svg-child-props))
                       (str/fmt ".%s {\n%s\n}" selector properties)
                       (when (cfh/text-shape? shape) (text-css-fn shape))]))))))

(defn get-css-property
  ([objects shape property]
   (get-css-property objects shape property nil))

  ([objects shape property options]
   (-> shape
       (shape->css-property objects property options)
       (format-css-property options))))

(defn get-css-value
  "Get the CSS value for a given property of a shape."
  ([objects shape property]
   (get-css-value objects shape property nil))

  ([objects shape property options]
   (when-let [prop (shape->css-property shape objects property options)]
     (format-css-value prop options))))

(defn generate-style
  ([objects root-shapes all-shapes]
   (generate-style objects root-shapes all-shapes nil))
  ([objects root-shapes all-shapes {:keys [with-prelude?] :or {with-prelude? true} :as options}]
   (let [options (assoc options :root-shapes (into #{} (map :id) root-shapes))]
     (dm/str
      (if with-prelude? prelude "")
      (->> all-shapes
           (keep #(get-shape-css-selector % objects options))
           (str/join "\n\n"))))))

(defn shadow->css
  [shadow]
  (dm/str "box-shadow: " (format-shadow->css shadow {}) ";"))

;; --- Pure CSS declaration helpers (shared by frontend inspect and backend codegen)

(defn- first-text-style
  [shape k]
  (when-let [content (:content shape)]
    (some (fn [node]
            (when (some? (get node k))
              (get node k)))
          (types.text/node-seq content))))

(defn- shape-fill
  [shape]
  (first (remove :hidden (:fills shape))))

(defn- first-text-fill-color
  [shape]
  (when-let [content (:content shape)]
    (some (fn [node]
            (or (:fill-color (shape-fill node))
                (:fill-color node)))
          (types.text/node-seq content))))

(defn shape-fill-color
  [shape]
  (or (:fill-color (shape-fill shape))
      (first-text-fill-color shape)
      (:fill-color shape)
      (:fill shape)))

(defn fill->css-declarations
  [shape]
  (if-let [color (shape-fill-color shape)]
    (if (cfh/text-shape? shape)
      {:color color}
      {:background-color color})
    {}))

(defn stroke->css-declarations
  [shape]
  (if-let [stroke (first (remove :hidden (:strokes shape)))]
    (if (= :none (:stroke-style stroke))
      {}
      (if-let [color (:stroke-color stroke)]
        {:border (dm/fmt "% % %"
                         (dm/str (or (:stroke-width stroke) 1) "px")
                         (or (some-> (:stroke-style stroke) name) "solid")
                         color)}
        {}))
    {}))

(defn radius->css-declarations
  [{:keys [type r1 r2 r3 r4 rx border-radius]}]
  (cond
    (= type :circle)
    {:border-radius "50%"}

    (and (number? border-radius) (pos? border-radius))
    {:border-radius (dm/str border-radius "px")}

    (and (number? rx) (pos? rx))
    {:border-radius (dm/str rx "px")}

    (some #(and (number? %) (pos? %)) [r1 r2 r3 r4])
    (let [r1 (or r1 0)
          r2 (or r2 0)
          r3 (or r3 0)
          r4 (or r4 0)]
      (if (= r1 r2 r3 r4)
        {:border-radius (dm/str r1 "px")}
        {:border-radius (dm/str r1 "px " r2 "px " r3 "px " r4 "px")}))

    :else
    {}))

(defn shadow->css-declarations
  [shape]
  (let [shadows (or (not-empty (:shadows shape))
                    (when-let [shadow (:shadow shape)] [shadow]))]
    (if (seq shadows)
      {:box-shadow (str/join ", " (map #(format-shadow->css % {}) shadows))}
      {})))

(defn- font-size->css
  [value]
  (cond
    (number? value) (dm/str value "px")
    (string? value) (if (re-find #"[a-zA-Z%]" value) value (dm/str value "px"))
    :else "16px"))

(defn text->css-declarations
  [shape]
  (when (cfh/text-shape? shape)
    (let [get-style (fn [k] (or (first-text-style shape k) (get shape k)))]
      (cond-> {:font-size (font-size->css (get-style :font-size))}
        (some? (get-style :font-family)) (assoc :font-family (str (get-style :font-family)))
        (some? (get-style :font-weight)) (assoc :font-weight (str (get-style :font-weight)))
        (some? (get-style :text-align)) (assoc :text-align (str (get-style :text-align)))
        (some? (get-style :line-height)) (assoc :line-height (str (get-style :line-height)))))))

(defn layout->css-declarations
  [shape]
  (cond-> {}
    (:hidden shape) (assoc :display "none")
    (and (not (:hidden shape)) (ctl/flex-layout? shape)) (assoc :display "flex")
    (and (not (:hidden shape)) (ctl/grid-layout? shape)) (assoc :display "grid")
    (and (some? (:layout-flex-dir shape)) (ctl/flex-layout? shape))
    (assoc :flex-direction (name (:layout-flex-dir shape)))
    (some? (:layout-align-items shape))
    (assoc :align-items (name (:layout-align-items shape)))
    (some? (:layout-justify-content shape))
    (assoc :justify-content (name (:layout-justify-content shape)))
    (and (:opacity shape) (< (:opacity shape) 1))
    (assoc :opacity (str (:opacity shape)))))

(defn shape->css-declarations
  [shape]
  (merge (fill->css-declarations shape)
         (stroke->css-declarations shape)
         (radius->css-declarations shape)
         (shadow->css-declarations shape)
         (text->css-declarations shape)
         (layout->css-declarations shape)))
