;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns app.common.code-gen.style-css-formats
  (:require
   [app.common.data :as d]
   [app.common.data.macros :as dm]
   [app.common.math :as mth]
   [app.common.types.color :as cc]
   [cuerdas.core :as str]))

(def css-formatters
  {:left                      :position
   :top                       :position
   :width                     :size
   :height                    :size
   :max-height                :size
   :max-block-size            :size
   :min-height                :size
   :min-block-size            :size
   :max-width                 :size
   :max-inline-size           :size
   :min-width                 :size
   :min-inline-size           :size
   :background                :color
   :border                    :border
   :border-radius             :string-or-size-array
   :border-start-start-radius :string-or-size-array
   :border-start-end-radius   :string-or-size-array
   :border-end-start-radius   :string-or-size-array
   :border-end-end-radius     :string-or-size-array
   :border-width              :border-width
   :border-block-start-width  :border-width
   :border-inline-end-width   :border-width
   :border-block-end-width    :border-width
   :border-inline-start-width :border-width
   :border-style              :border-style
   :border-color              :border-color
   :box-shadow                :shadows
   :filter                    :blur
   :backdrop-filter           :background-blur
   :gap                       :size-array
   :row-gap                   :size-array
   :column-gap                :size-array
   :padding                   :size-array
   :padding-inline-start      :size-array
   :padding-inline-end        :size-array
   :padding-block-start       :size-array
   :padding-block-end         :size-array
   :margin                    :size-array
   :margin-block-start        :size-array
   :margin-block-end          :size-array
   :margin-inline-start       :size-array
   :margin-inline-end         :size-array
   :grid-template-rows        :tracks
   :grid-template-columns     :tracks})

(defn- format-number
  ([value]
   (format-number value nil))
  ([value {:keys [precision] :or {precision 2}}]
   (let [value (if (string? value) (d/parse-double value) value)]
     (when (d/num? value)
       (let [value (mth/precision value precision)]
         (dm/str value))))))

(defn- format-percent
  ([value]
   (format-percent value nil))
  ([value {:keys [precision] :or {precision 2}}]
   (let [value (if (string? value) (d/parse-double value) value)]
     (when (d/num? value)
       (let [percent-val (mth/precision (* value 100) precision)]
         (dm/str percent-val "%"))))))

(defn- format-pixels
  ([value]
   (format-pixels value nil))
  ([value {:keys [precision] :or {precision 2}}]
   (let [value (if (string? value) (d/parse-double value) value)]
     (when (d/num? value)
       (let [value (mth/precision value precision)]
         (dm/str value "px"))))))

(defn- format-matrix
  ([mtx]
   (format-matrix mtx 2))
  ([{:keys [a b c d e f]} precision]
   (dm/fmt "matrix(%, %, %, %, %, %)"
           (mth/to-fixed a precision)
           (mth/to-fixed b precision)
           (mth/to-fixed c precision)
           (mth/to-fixed d precision)
           (mth/to-fixed e precision)
           (mth/to-fixed f precision))))

(defn- gradient->css
  [{:keys [type stops]}]
  (let [parse-stop
        (fn [{:keys [offset color opacity]}]
          (let [[r g b] (cc/hex->rgb color)]
            (str/fmt "rgba(%s, %s, %s, %s) %s" r g b opacity (str (* offset 100) "%"))))
        stops-css (str/join "," (map parse-stop stops))]
    (if (= type :linear)
      (str/fmt "linear-gradient(to bottom, %s)" stops-css)
      (str/fmt "radial-gradient(circle, %s)" stops-css))))

(defn- color->format->background
  [{:keys [color opacity gradient]} format]
  (let [opacity (or opacity 1)]
    (cond
      (and gradient (not= :multiple gradient))
      (gradient->css gradient)

      (not= color :multiple)
      (case format
        :rgba (let [[r g b] (cc/hex->rgb color)]
                (str/fmt "rgba(%s)" (cc/format-rgba [r g b opacity])))

        :hsla (let [[h s l] (cc/hex->hsl color)]
                (str/fmt "hsla(%s)" (cc/format-hsla [h s l opacity])))

        :hex (str color (str/upper (d/opacity-to-hex opacity))))

      :else "transparent")))

(defn- default-resolve-media
  [media]
  (or (:data-uri media)
      (dm/str "/assets/by-file-media-id/" (:id media))))

(defn format-color-value
  "Format a color value to a CSS compatible string based on the given format."
  [value options]
  (let [format (get options :format :hex)]
    (cond
      (:image value)
      (let [resolve-media (or (:resolve-media options) default-resolve-media)
            image-url     (resolve-media (:image value))
            opacity-color (when (not= (:opacity value) 1)
                            (gradient->css {:type :linear
                                            :stops [{:color "#FFFFFF" :opacity (:opacity value)}
                                                    {:color "#FFFFFF" :opacity (:opacity value)}]}))]
        (if opacity-color
          ;; CSS doesn't allow setting directly opacity to background image, we should add a dummy gradient to get it
          (dm/fmt "%, url(%) no-repeat center center / cover" opacity-color image-url)
          (dm/fmt "url(%) no-repeat center center / cover" image-url)))

      (not= (:opacity value) 1)
      (color->format->background value format)

      :else
      (color->format->background value format))))

(defn format-shadow->css
  [{:keys [style offset-x offset-y blur spread color]} options]
  (let [css-color (format-color-value color options)]
    (dm/str
     (if (= style :inner-shadow) "inset " "")
     (str/fmt "%spx %spx %spx %spx %s" offset-x offset-y blur spread css-color))))

(defn- format-position
  [value]
  (cond
    (number? value) (format-pixels value)
    :else value))

(defn- format-size
  [value]
  (cond
    (= value :fill) "100%"
    (= value :auto) "auto"
    (number? value) (format-pixels value)
    :else value))

(defn- format-color
  [value options]
  (let [format (get options :format :hex)]
    (format-color-value value (assoc options :format format))))

(defn- format-color-array
  [value options]
  (->> value
       (map #(format-color-value % options))
       (str/join ", ")))

(defn- format-border
  [{:keys [color style width]} options]
  (dm/fmt "% % %"
          (format-pixels width)
          (d/name style)
          (format-color-value color options)))

(defn- format-border-style
  [value]
  (d/name (:style value)))

(defn- format-border-width
  [value]
  (format-pixels (:width value)))

(defn- format-border-color
  [value options]
  (format-color (:color value) options))

(defn- format-size-array
  [value]
  (cond
    (and (coll? value) (d/not-empty? value))
    (->> value
         (map format-pixels)
         (str/join " "))

    (some? value)
    value))

(defn format-string-or-size-array
  [value]
  (cond
    (string? value)
    value

    (and (coll? value) (d/not-empty? value))
    (->> value
         (map format-pixels)
         (str/join " "))

    (some? value)
    value))

(defn- format-keyword
  [value]
  (d/name value))

(defn- format-tracks
  [value]
  (->> value
       (map (fn [{:keys [type value]}]
              (case type
                :flex (dm/str (format-number value) "fr")
                :percent (format-percent (/ value 100))
                :auto "auto"
                (format-pixels value))))
       (str/join " ")))

(defn- format-shadow
  [value options]
  (->> value
       (map #(format-shadow->css % options))
       (str/join ", ")))

(defn format-blur
  [value]
  (dm/fmt "blur(%)" (format-pixels value)))

(defn- format-matrix-value
  [value]
  (format-matrix value))

(defn format-value
  "Get the appropriate value formatter function for a given CSS property."
  [property value options]
  (let [property (get css-formatters property)]
    (case property
      :position (format-position value)
      :size (format-size value)
      :color (format-color value options)
      :color-array (format-color-array value options)
      :border (format-border value options)
      :border-style (format-border-style value)
      :border-width (format-border-width value)
      :border-color (format-border-color value options)
      :size-array (format-size-array value)
      :string-or-size-array (format-string-or-size-array value)
      :keyword (format-keyword value)
      :tracks (format-tracks value)
      :shadows (format-shadow value options)
      :blur (format-blur value)
      :background-blur (format-blur value)
      :matrix (format-matrix-value value)
      (if (keyword? value) (d/name value) value))))
