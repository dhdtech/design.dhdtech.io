;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns app.mcp.tokens
  (:require
   [app.common.data :as d]
   [app.common.exceptions :as ex]
   [app.common.files.changes :as cfc]
   [app.common.files.changes-builder :as cb]
   [app.common.files.helpers :as cfh]
   [app.common.files.tokens :as cfo]
   [app.common.types.color :as clr]
   [app.common.types.fills :as types.fills]
   [app.common.types.shape.layout :as ctl]
   [app.common.types.stroke :as stroke]
   [app.common.types.text :as txt]
   [app.common.types.token :as cto]
   [app.common.types.tokens-lib :as ctob]
   [app.common.types.tokens-status :as ctos]
   [app.common.uuid :as uuid]
   [clojure.set :as set]
   [clojure.string :as str]))

;; --- HELPERS

(defn- raise-invalid-op!
  [hint]
  (ex/raise :type :validation
            :code :invalid-op
            :hint hint))

(defn- normalize-name!
  [name label]
  (when-not (and (string? name) (seq (str/trim name)))
    (raise-invalid-op! (str "Invalid " label ": " (pr-str name))))
  name)

(defn- normalize-token-type!
  [type]
  (let [type (cond
               (keyword? type) type
               (string? type)  (or (get cto/dtcg-token-type->token-type type)
                                   (keyword type))
               :else           nil)]
    (when-not (contains? cto/token-types type)
      (raise-invalid-op! (str "Unknown token type: " (pr-str type))))
    type))

(defn- apply-local
  [library-data changes]
  (cfc/process-changes library-data (:redo-changes changes)))

(defn- with-library-data
  [library-data]
  (-> (cb/empty-changes)
      (cb/with-library-data library-data)))

(defn- ensure-editable-tokens!
  [library-data]
  (when (some? (:tokens-source library-data))
    (raise-invalid-op!
     "Token library comes from an external token source; edit the source file instead")))

;; --- TOKEN CATALOG OPS

(defn add-token-set
  [library-data id name]
  (ensure-editable-tokens! library-data)
  (normalize-name! name "token set name")
  (let [lib      (or (cfo/get-tokens-lib library-data)
                     (ctob/make-tokens-lib))
        set-name (ctob/normalize-set-name name)
        _        (when (some #(= set-name (ctob/get-name %))
                             (ctob/get-sets lib))
                   (raise-invalid-op!
                    (str "Token set already exists: " (pr-str name))))
        token-set (try
                    (ctob/make-token-set :id id :name name)
                    (catch Exception cause
                      (raise-invalid-op!
                       (str "Invalid token set: " (ex-message cause)))))
        changes  (-> (with-library-data library-data)
                     (cb/set-token-set id token-set))]
    {:local-data (apply-local library-data changes)
     :changes changes
     :id id}))

(defn add-token
  [library-data set-id token-id {:keys [name type value description]}]
  (ensure-editable-tokens! library-data)
  (normalize-name! name "token name")
  (when (nil? value)
    (raise-invalid-op! "add-token requires :value"))
  (let [lib        (or (cfo/get-tokens-lib library-data)
                       (raise-invalid-op! "Token library is not initialized"))
        _          (or (ctob/get-set lib set-id)
                       (raise-invalid-op!
                        (str "Unknown token set: " (pr-str set-id))))
        token-type (normalize-token-type! type)
        _          (when (contains? (ctob/get-tokens lib set-id) name)
                     (raise-invalid-op!
                      (str "Token already exists: " (pr-str name))))
        attrs      (cond-> {:id token-id
                            :name name
                            :type token-type
                            :value value}
                     (some? description) (assoc :description description))
        token      (try
                     (apply ctob/make-token (mapcat identity attrs))
                     (catch Exception cause
                       (raise-invalid-op!
                        (str "Invalid token: " (ex-message cause)))))
        changes    (-> (with-library-data library-data)
                       (cb/set-token set-id token-id token))]
    {:local-data (apply-local library-data changes)
     :changes changes
     :id token-id}))

(defn add-token-theme
  [library-data id {:keys [group name sets]}]
  (ensure-editable-tokens! library-data)
  (normalize-name! name "theme name")
  (let [lib      (or (cfo/get-tokens-lib library-data)
                     (raise-invalid-op! "Token library is not initialized"))
        group    (or group "")
        set-names (mapv ctob/normalize-set-name (or sets []))
        missing  (remove #(ctob/get-set-by-name lib %) set-names)
        _        (when (seq missing)
                   (raise-invalid-op!
                    (str "Unknown token sets: " (pr-str (vec missing)))))
        _        (when (ctob/get-theme-by-name lib group name)
                   (raise-invalid-op!
                    (str "Token theme already exists: " (pr-str name))))
        theme    (try
                   (apply ctob/make-token-theme
                          (mapcat identity {:id id
                                            :group group
                                            :name name
                                            :sets (set set-names)}))
                   (catch Exception cause
                     (raise-invalid-op!
                      (str "Invalid token theme: " (ex-message cause)))))
        changes  (-> (with-library-data library-data)
                     (cb/set-token-theme id theme))]
    {:local-data (apply-local library-data changes)
     :changes changes
     :id id}))

(defn set-token-set-active
  [library-data set-id active?]
  (ensure-editable-tokens! library-data)
  (let [library-data (cfo/ensure-tokens-lib library-data)
        lib          (cfo/get-tokens-lib library-data)
        _            (or (ctob/get-set lib set-id)
                         (raise-invalid-op!
                          (str "Unknown token set: " (pr-str set-id))))
        status       (or (cfo/get-tokens-status library-data)
                         (ctos/make-tokens-status))
        status'      (cfo/set-set-active status lib set-id (boolean active?))
        changes      (-> (with-library-data library-data)
                         (cb/set-tokens-status status'))]
    {:local-data (apply-local library-data changes)
     :changes changes
     :id set-id}))

;; --- TOKEN RESOLUTION

(defn active-tokens-map
  [library-data]
  (ensure-editable-tokens! library-data)
  (let [library-data (cfo/ensure-tokens-lib library-data)
        lib          (cfo/get-tokens-lib library-data)
        status       (cfo/get-tokens-status library-data)]
    (into {}
          (cfo/get-tokens-in-active-sets status lib))))

(declare resolve-value*)

(defn- resolve-token*
  [tokens-by-name token-name visited stack]
  (when (contains? visited token-name)
    (raise-invalid-op!
     (str "Token reference cycle: " (str/join " -> " (conj stack token-name)))))
  (if-let [token (get tokens-by-name token-name)]
    (resolve-value* tokens-by-name (:value token)
                    (conj visited token-name)
                    (conj stack token-name))
    (if (empty? stack)
      (raise-invalid-op! (str "Unknown token: " (pr-str token-name)))
      (raise-invalid-op! (str "Missing token reference: {" token-name "}")))))

(defn- resolve-value*
  [tokens-by-name value visited stack]
  (cond
    (string? value)
    (let [refs (cto/find-token-value-references value)]
      (if (empty? refs)
        value
        (if-let [[_ ref] (re-matches #"^\s*\{([^}]*)\}\s*$" value)]
          (resolve-token* tokens-by-name ref visited stack)
          (str/replace value #"\{([^}]*)\}"
                       (fn [[_ ref]]
                         (let [resolved (resolve-token* tokens-by-name ref
                                                        visited stack)]
                           (if (string? resolved)
                             resolved
                             (pr-str resolved))))))))

    (map? value)
    (into {}
          (map (fn [[k v]]
                 [k (resolve-value* tokens-by-name v visited stack)]))
          value)

    (sequential? value)
    (mapv #(resolve-value* tokens-by-name % visited stack) value)

    :else value))

(defn- parse-number-value
  [value]
  (if-let [{parsed :value} (cfo/parse-token-value value)]
    parsed
    value))

(defn- parse-resolved-value
  [value]
  (cond
    (string? value)
    (parse-number-value value)

    (map? value)
    (into {}
          (map (fn [[k v]] [k (parse-resolved-value v)]))
          value)

    (sequential? value)
    (mapv parse-resolved-value value)

    :else value))

(defn- parse-typography-line-height
  [line-height font-size]
  (if-let [{parsed :value unit :unit} (cfo/parse-token-value line-height)]
    (case unit
      "%" (/ parsed 100.0)
      "px" (if (and (number? font-size) (pos? font-size))
             (/ parsed (double font-size))
             parsed)
      parsed)
    line-height))

(defn- parse-typography-value
  [value]
  (if (map? value)
    (let [parsed    (reduce-kv
                     (fn [acc k v]
                       (let [k (keyword k)]
                         (assoc acc k
                                (case k
                                  (:font-size :letter-spacing) (parse-number-value v)
                                  (:font-weight :line-height :font-family
                                                :text-case :text-decoration :font-style) v
                                  (parse-resolved-value v)))))
                     {}
                     value)
          font-size (:font-size parsed)]
      (cond-> parsed
        (contains? parsed :line-height)
        (assoc :line-height
               (parse-typography-line-height (:line-height parsed) font-size))))
    (parse-resolved-value value)))

(defn resolve-token-value
  "Resolve a token value through `{token.name}` references.
  Throws a `:validation/:invalid-op` on missing references or cycles."
  ([tokens-by-name token-name]
   (resolve-token-value tokens-by-name token-name nil))
  ([tokens-by-name token-name token-type]
   (let [resolved (resolve-token* tokens-by-name token-name #{} [])]
     (if (= token-type :typography)
       (parse-typography-value resolved)
       (parse-resolved-value resolved)))))

;; --- TOKEN APPLICATION

(def ^:private properties-by-type
  {:color           {:default #{:fill}                :allowed cto/color-keys}
   :border-radius   {:default cto/border-radius-keys  :allowed cto/border-radius-keys}
   :dimensions      {:default #{:width :height}
                     :allowed (set/union cto/dimensions-keys cto/axis-keys)}
   :sizing          {:default #{:width :height}       :allowed cto/sizing-keys}
   :spacing         {:default #{:row-gap :column-gap} :allowed cto/spacing-keys}
   :stroke-width    {:default cto/stroke-width-keys   :allowed cto/stroke-width-keys}
   :opacity         {:default #{:opacity}             :allowed cto/opacity-keys}
   :rotation        {:default #{:rotation}            :allowed cto/rotation-keys}
   :number          {:default #{:rotation}            :allowed cto/number-keys}
   :shadow          {:default #{:shadow}              :allowed cto/shadow-keys}
   :font-family     {:default cto/font-family-keys    :allowed cto/font-family-keys}
   :font-size       {:default cto/font-size-keys      :allowed cto/font-size-keys}
   :font-weight     {:default cto/font-weight-keys    :allowed cto/font-weight-keys}
   :letter-spacing  {:default cto/letter-spacing-keys :allowed cto/letter-spacing-keys}
   :text-case       {:default cto/text-case-keys      :allowed cto/text-case-keys}
   :text-decoration {:default cto/text-decoration-keys :allowed cto/text-decoration-keys}
   :typography      {:default cto/typography-token-keys :allowed cto/typography-keys}})

(defn- normalize-property-key
  [prop]
  (let [text (cond
               (keyword? prop) (name prop)
               (string? prop)  prop
               :else           nil)]
    (when-not text
      (raise-invalid-op! (str "Invalid token property: " (pr-str prop))))
    (keyword (-> text
                 (str/replace #"([a-z0-9])([A-Z])" "$1-$2")
                 str/lower-case))))

(defn- normalize-properties!
  [token-type properties]
  (let [{:keys [default allowed]} (get properties-by-type token-type)]
    (when-not allowed
      (raise-invalid-op!
       (str "Token type cannot be applied to shapes: " (pr-str token-type))))
    (let [props (if (seq properties)
                  (into #{} (map normalize-property-key) properties)
                  default)]
      (when-not (set/subset? props allowed)
        (raise-invalid-op!
         (str "Token properties " (pr-str (vec props))
              " are not valid for token type " (pr-str token-type))))
      props)))

(defn- parse-hex-color!
  [value]
  (let [value (when (string? value) (str/trim value))]
    (cond
      (and value (clr/hex-color-string? value))
      {:hex value :opacity 1}

      (and value (re-matches #"#[0-9a-fA-F]{8}" value))
      {:hex (subs value 0 7)
       :opacity (/ (Integer/parseInt (subs value 7 9) 16) 255.0)}

      :else
      (raise-invalid-op! (str "Invalid color token value: " (pr-str value))))))

(defn- number-value!
  [attr value]
  (if (number? value)
    value
    (raise-invalid-op! (str "Invalid " (name attr) " token value: " (pr-str value)))))

(defn- update-text-style
  [shape attrs]
  (when-not (cfh/text-shape? shape)
    (raise-invalid-op!
     (str "Text token properties require a text shape: " (pr-str (keys attrs)))))
  (let [node-pred (fn [node]
                    (or (txt/is-text-node? node)
                        (txt/is-paragraph-node? node)))]
    (txt/update-text-content shape node-pred d/txt-merge attrs)))

(defn- number->text
  [value]
  (if (and (number? value) (== value (long value)))
    (str (long value))
    (str value)))

(defn- text-attr-map
  [prop value]
  (case prop
    :font-size       {:font-size (number->text value)}
    :font-family     {:font-family (if (sequential? value)
                                     (cto/join-font-family value)
                                     value)}
    :font-weight     (let [variant (cto/valid-font-weight-variant
                                    (if (number? value)
                                      (number->text value)
                                      value))]
                       (if variant
                         (cond-> {:font-weight (:weight variant)}
                           (:style variant)
                           (assoc :font-style (:style variant)))
                         {:font-weight (number->text value)}))
    :letter-spacing  {:letter-spacing (number->text value)}
    :line-height     {:line-height value}
    :text-case       {:text-transform (if (keyword? value) (name value) value)}
    :text-decoration {:text-decoration (case value
                                         "strike-through" "line-through"
                                         value)}
    {}))

(defn- color->fill
  [value]
  (let [{:keys [hex opacity]} (parse-hex-color! value)]
    {:fill-color hex :fill-opacity opacity}))

(defn- apply-fill
  [shape value]
  (let [fill (color->fill value)]
    (if (cfh/text-shape? shape)
      (let [node-pred (fn [node]
                        (or (txt/is-text-node? node)
                            (txt/is-paragraph-node? node)))]
        (txt/update-text-content
         shape node-pred
         (fn [node _]
           (update node :fills types.fills/assoc 0 fill))
         nil))
      (update shape :fills types.fills/assoc 0 fill))))

(defn- apply-stroke-color
  [shape value]
  (let [{:keys [hex opacity]} (parse-hex-color! value)
        stroke (or (first (:strokes shape)) stroke/default-stroke)
        stroke (assoc stroke
                      :stroke-color hex
                      :stroke-opacity opacity)]
    (if (seq (:strokes shape))
      (assoc-in shape [:strokes 0] stroke)
      (assoc shape :strokes [stroke]))))

(defn- apply-stroke-width-side
  [shape prop value]
  (let [value  (number-value! prop value)
        stroke (stroke/materialize-stroke-side-widths
                (first (:strokes shape)) #{prop} value)]
    (if (seq (:strokes shape))
      (assoc-in shape [:strokes 0] stroke)
      (assoc shape :strokes [stroke]))))

(defn- value->shadow
  [value]
  (when-not (sequential? value)
    (raise-invalid-op! (str "Invalid shadow token value: " (pr-str value))))
  (mapv (fn [{:keys [offset-x offset-y blur spread color inset]}]
          (let [{:keys [hex opacity]} (parse-hex-color! color)]
            {:id (uuid/next)
             :hidden false
             :offset-x (number-value! :offset-x offset-x)
             :offset-y (number-value! :offset-y offset-y)
             :blur (max 0 (number-value! :blur blur))
             :spread (number-value! :spread spread)
             :color {:color hex :opacity opacity}
             :style (if inset :inner-shadow :drop-shadow)}))
        value))

(defn- apply-typography
  [shape value]
  (if-not (map? value)
    (raise-invalid-op! (str "Invalid typography token value: " (pr-str value)))
    (let [attrs (reduce (fn [acc [k v]]
                          (merge acc (text-attr-map (keyword k) v)))
                        {}
                        value)]
      (update-text-style shape attrs))))

(defn- typography-subvalue
  [value prop]
  (or (get value prop)
      (get value (name prop))))

(def ^:private geometry-props
  #{:x :y :width :height :rotation})

(def ^:private padding-props
  #{:p1 :p2 :p3 :p4})

(def ^:private margin-props
  #{:m1 :m2 :m3 :m4})

(def ^:private gap-props
  #{:row-gap :column-gap})

(def ^:private layout-props
  (set/union padding-props gap-props))

(defn- apply-prop
  [shape prop value]
  (case prop
    :fill
    (apply-fill shape value)

    :stroke-color
    (apply-stroke-color shape value)

    (:stroke-width-top :stroke-width-right :stroke-width-bottom :stroke-width-left)
    (apply-stroke-width-side shape prop value)

    :stroke-width
    (apply-stroke-width-side shape :stroke-width-top value)

    :opacity
    (let [value (number-value! prop value)]
      (when-not (and (<= 0 value) (<= value 1))
        (raise-invalid-op! (str "Invalid opacity token value: " (pr-str value))))
      (assoc shape :opacity value))

    (:r1 :r2 :r3 :r4
         :layout-item-min-w :layout-item-min-h
         :layout-item-max-w :layout-item-max-h)
    (assoc shape prop (number-value! prop value))

    (:p1 :p2 :p3 :p4)
    (let [value (number-value! prop value)]
      (-> shape
          (update :layout-padding #(assoc (or % {}) prop value))
          (assoc :layout-padding-type :multiple)))

    (:m1 :m2 :m3 :m4)
    (let [value (number-value! prop value)]
      (-> shape
          (update :layout-item-margin #(assoc (or % {}) prop value))
          (assoc :layout-item-margin-type :multiple)))

    (:row-gap :column-gap)
    (let [value (number-value! prop value)]
      (update shape :layout-gap #(assoc (or % {}) prop value)))

    :shadow
    (assoc shape :shadow (value->shadow value))

    (:font-size :font-family :font-weight :letter-spacing :line-height
                :text-case :text-decoration)
    (update-text-style shape (text-attr-map prop value))

    :typography
    (apply-typography shape value)

    shape))

(defn- merge-applied-tokens
  [shape token-name token-type props]
  (let [remove-attrs (cond
                       (= token-type :typography)
                       cto/typography-keys

                       (seq (set/intersection props cto/typography-keys))
                       cto/typography-token-keys

                       :else #{})
        applied (get shape :applied-tokens)
        applied (if (and (seq remove-attrs) (seq applied))
                  (not-empty (apply dissoc applied remove-attrs))
                  applied)
        shape   (cond-> shape
                  (some? applied) (assoc :applied-tokens applied)
                  (nil? applied)  (dissoc :applied-tokens))]
    (cto/apply-token-to-shape {:shape shape
                               :token {:name token-name}
                               :attributes props})))

(defn apply-token
  "Apply the active token `token-name` to `shape`. Returns
  `{:shape shape' :geometry <geometry-attrs>}`."
  ([library-data shape token-name properties]
   (apply-token library-data shape token-name properties nil))
  ([library-data shape token-name properties objects]
   (let [tokens-by-name (active-tokens-map library-data)
         token          (get tokens-by-name token-name)
         _              (when-not token
                          (raise-invalid-op!
                           (str "Unknown token: " (pr-str token-name))))
         token-type     (:type token)
         props          (normalize-properties! token-type properties)
         _              (when (and (not (cfh/text-shape? shape))
                                   (seq (set/intersection props cto/typography-keys)))
                          (raise-invalid-op!
                           (str "Text token properties require a text shape: "
                                (pr-str (vec props)))))
         _              (when (and (seq (set/intersection props layout-props))
                                   (not (ctl/any-layout? shape)))
                          (raise-invalid-op!
                           (str "Layout token properties require a layout shape: "
                                (pr-str (vec (set/intersection props layout-props))))))
         _              (when (and (seq (set/intersection props margin-props))
                                   (not (and objects
                                             (ctl/any-layout-immediate-child?
                                              objects shape))))
                          (raise-invalid-op!
                           (str "Margin token properties require a layout parent: "
                                (pr-str (vec (set/intersection props margin-props))))))
         resolved       (resolve-token-value tokens-by-name token-name token-type)
         geometry       (into {}
                              (map (fn [prop]
                                     [prop (number-value! prop resolved)]))
                              (filter geometry-props props))
         shape'         (reduce (fn [shape prop]
                                  (let [prop-value (if (and (= token-type :typography)
                                                            (not= prop :typography))
                                                     (typography-subvalue resolved prop)
                                                     resolved)]
                                    (apply-prop shape prop prop-value)))
                                shape
                                (remove geometry-props props))]
     {:shape    (merge-applied-tokens shape' token-name token-type props)
      :geometry geometry})))
