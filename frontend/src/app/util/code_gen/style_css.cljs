;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns app.util.code-gen.style-css
  (:require
   [app.common.code-gen.common :as cgc]
   [app.common.code-gen.style-css :as cc]
   [app.common.data.macros :as dm]
   [app.common.text :as legacy.txt]
   [app.common.types.text :as types.text]
   [app.config :as cfg]
   [app.main.ui.shapes.text.styles :as sts]
   [cuerdas.core :as str]))

(defn- with-resolver
  [options]
  (assoc (or options {}) :resolve-media cfg/resolve-file-media))

(declare generate-text-css)

(defn- with-text-css
  [options]
  (assoc (with-resolver options) :generate-text-css generate-text-css))

(def prelude cc/prelude)
(def shape-wrapper-css-properties cc/shape-wrapper-css-properties)
(def shape-css-properties cc/shape-css-properties)
(def shape->css-property cc/shape->css-property)
(def shape->wrapper-css-properties cc/shape->wrapper-css-properties)
(def shape->wrapper-child-css-properties cc/shape->wrapper-child-css-properties)
(def shape->svg-props cc/shape->svg-props)
(def shape->css-properties cc/shape->css-properties)

(defn format-js-styles
  [properties _options]
  (cc/format-css-properties
   (->> (.keys js/Object properties)
        (remove #(str/starts-with? % "--"))
        (mapv (fn [key]
                [(str/kebab key) (unchecked-get properties key)])))
   (with-resolver nil)))

(defn node->css
  [shape shape-selector node]
  (let [properties
        (case (:type node)
          (:root "root")
          (sts/generate-root-styles shape node true)

          (:paragraph-set "paragraph-set")
          (sts/generate-paragraph-set-styles shape)

          (:paragraph "paragraph")
          (sts/generate-paragraph-styles shape node)

          (sts/generate-text-styles shape node))]
    (dm/fmt
     ".% {\n%\n}"
     (dm/str shape-selector " ." (:$id node))
     (format-js-styles properties nil))))

(defn generate-text-css
  [shape]
  (let [selector (cgc/shape->selector shape)]
    (->> shape
         :content
         (legacy.txt/index-content)
         (types.text/node-seq)
         (map #(node->css shape selector %))
         (str/join "\n"))))

(defn format-css-value
  ([[property value] options]
   (cc/format-css-value [property value] (with-resolver options)))
  ([property value options]
   (cc/format-css-value property value (with-resolver options))))

(defn format-css-property
  [property options]
  (cc/format-css-property property (with-resolver options)))

(defn format-css-properties
  [properties options]
  (cc/format-css-properties properties (with-resolver options)))

(defn get-shape-properties-css
  ([objects shape properties]
   (get-shape-properties-css objects shape properties nil))
  ([objects shape properties options]
   (cc/get-shape-properties-css objects shape properties (with-resolver options))))

(defn get-shape-css-selector
  ([objects shape]
   (get-shape-css-selector shape objects nil))
  ([shape objects options]
   (cc/get-shape-css-selector shape objects (with-text-css options))))

(defn get-css-property
  ([objects shape property]
   (get-css-property objects shape property nil))
  ([objects shape property options]
   (cc/get-css-property objects shape property (with-resolver options))))

(defn get-css-value
  ([objects shape property]
   (get-css-value objects shape property nil))
  ([objects shape property options]
   (cc/get-css-value objects shape property (with-resolver options))))

(defn generate-style
  ([objects root-shapes all-shapes]
   (generate-style objects root-shapes all-shapes nil))
  ([objects root-shapes all-shapes options]
   (cc/generate-style objects root-shapes all-shapes (with-text-css options))))

(defn shadow->css
  [shadow]
  (cc/shadow->css shadow))

(def fill->css-declarations cc/fill->css-declarations)
(def stroke->css-declarations cc/stroke->css-declarations)
(def radius->css-declarations cc/radius->css-declarations)
(def shadow->css-declarations cc/shadow->css-declarations)
(def text->css-declarations cc/text->css-declarations)
(def layout->css-declarations cc/layout->css-declarations)
(def shape->css-declarations cc/shape->css-declarations)
