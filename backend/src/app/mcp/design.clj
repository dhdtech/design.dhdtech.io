;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns app.mcp.design
  (:require
   [app.binfile.common :as bfc]
   [app.common.data :as d]
   [app.common.exceptions :as ex]
   [app.common.files.changes :as cfc]
   [app.common.files.changes-builder :as cb]
   [app.common.files.helpers :as cfh]
   [app.common.files.shapes-builder :as sb]
   [app.common.geom.modifiers :as gm]
   [app.common.geom.point :as gpt]
   [app.common.geom.shapes :as gsh]
   [app.common.logic.groups :as groups]
   [app.common.logic.libraries :as cll]
   [app.common.schema :as sm]
   [app.common.types.component :as ctk]
   [app.common.types.components-list :as ctkl]
   [app.common.types.container :as ctn]
   [app.common.types.fills :as types.fills]
   [app.common.types.modifiers :as ctm]
   [app.common.types.page :as ctp]
   [app.common.types.shape :as cts]
   [app.common.types.shape.layout :as ctl]
   [app.common.types.text :as txt]
   [app.common.types.token :as cto]
   [app.common.uuid :as uuid]
   [app.db :as db]
   [app.mcp.libraries :as mcp.libraries]
   [app.mcp.svg :as mcp.svg]
   [app.mcp.tokens :as mcp.tokens]
   [app.rpc.commands.files :as files]
   [app.rpc.commands.files-update :as files-update]
   [clojure.string :as str]
   [clojure.walk :as walk]))

;; --- SCHEMAS

(def ^:private schema:page-id
  [:or ::sm/uuid :string])

(def ^:private schema:ref
  [:string {:min 1 :max 250}])

(def ^:private schema:shape-op-common
  [[:page-id schema:page-id]
   [:ref {:optional true} schema:ref]
   [:parent-id {:optional true} schema:page-id]
   [:name {:optional true} [:string {:min 1}]]
   [:x ::sm/safe-number]
   [:y ::sm/safe-number]
   [:width ::sm/safe-number]
   [:height ::sm/safe-number]
   [:fills {:optional true} types.fills/schema:fills]])

(def ^:private schema:grow-type
  [:or
   [:enum :auto-width :auto-height :fixed]
   [:enum "auto-width" "auto-height" "fixed"]])

(def ^:private known-op-names
  #{"add-page" "rename-page" "reorder-page" "delete-page"
    "add-board" "add-rectangle" "add-ellipse" "add-text" "add-path" "add-svg"
    "add-image" "set-image-fill"
    "update-shape" "delete-shape" "reparent-shape" "reorder-shape"
    "group" "ungroup" "clone-shape"
    "set-layout" "remove-layout" "set-child-layout" "set-grid-cell"
    "create-component" "instantiate-component" "detach-component" "delete-component"
    "add-library-color" "update-library-color" "delete-library-color"
    "add-library-typography" "update-library-typography" "delete-library-typography"
    "add-token-set" "add-token" "add-token-theme"
    "set-token-set-active" "apply-token"
    "regenerate-text-position-data" "reparent-page-shapes"})

(def ^:private schema:unknown-op
  [:and
   [:or :keyword :string]
   [:fn (fn [op]
          (and (or (keyword? op) (string? op))
               (not (contains? known-op-names (name op)))))]])

(def schema:op
  [:or
   [:map
    [:op [:or [:= :add-page] [:= "add-page"]]]
    [:name [:string {:min 1}]]
    [:ref {:optional true} schema:ref]]
   [:map
    [:op [:or [:= :rename-page] [:= "rename-page"]]]
    [:page-id schema:page-id]
    [:name [:string {:min 1}]]]
   [:map
    [:op [:or [:= :reorder-page] [:= "reorder-page"]]]
    [:page-id schema:page-id]
    [:index [:int {:min 0}]]]
   [:map
    [:op [:or [:= :delete-page] [:= "delete-page"]]]
    [:page-id schema:page-id]]
   (into [:map
          [:op [:or [:= :add-board] [:= "add-board"]]]]
         schema:shape-op-common)
   (into [:map
          [:op [:or [:= :add-rectangle] [:= "add-rectangle"]]]]
         schema:shape-op-common)
   (into [:map
          [:op [:or [:= :add-ellipse] [:= "add-ellipse"]]]]
         schema:shape-op-common)
   (into [:map
          [:op [:or [:= :add-text] [:= "add-text"]]]
          [:text :string]
          [:font-size {:optional true} [:or :string ::sm/number]]
          [:font-family {:optional true} :string]
          [:font-weight {:optional true} [:or :string ::sm/number]]
          [:align {:optional true} :string]
          [:vertical-align {:optional true} :string]
          [:line-height {:optional true} [:or :string ::sm/number]]
          [:letter-spacing {:optional true} [:or :string ::sm/number]]
          [:text-transform {:optional true} :string]
          [:text-decoration {:optional true} :string]
          [:grow-type {:optional true} schema:grow-type]]
         schema:shape-op-common)
   (into [:map
          [:op [:or [:= :add-path] [:= "add-path"]]]
          [:content {:optional true} [:vector :map]]]
         schema:shape-op-common)
   [:map
    [:op [:or [:= :add-svg] [:= "add-svg"]]]
    [:page-id schema:page-id]
    [:svg [:string {:min 1}]]
    [:x {:optional true} ::sm/safe-number]
    [:y {:optional true} ::sm/safe-number]
    [:parent-id {:optional true} schema:page-id]
    [:name {:optional true} [:string {:min 1}]]
    [:ref {:optional true} schema:ref]]
   [:map
    [:op [:or [:= :add-image] [:= "add-image"]]]
    [:page-id schema:page-id]
    [:ref {:optional true} schema:ref]
    [:parent-id {:optional true} schema:page-id]
    [:x ::sm/safe-number]
    [:y ::sm/safe-number]
    [:width ::sm/safe-number]
    [:height ::sm/safe-number]
    [:media-id schema:page-id]
    [:name {:optional true} [:string {:min 1}]]
    [:keep-aspect-ratio {:optional true} :boolean]]
   [:map
    [:op [:or [:= :set-image-fill] [:= "set-image-fill"]]]
    [:page-id {:optional true} schema:page-id]
    [:shape-id schema:page-id]
    [:media-id schema:page-id]
    [:keep-aspect-ratio {:optional true} :boolean]]
   [:map
    [:op [:or [:= :update-shape] [:= "update-shape"]]]
    [:page-id {:optional true} schema:page-id]
    [:shape-id schema:page-id]
    [:attrs :map]]
   [:map
    [:op [:or [:= :delete-shape] [:= "delete-shape"]]]
    [:page-id schema:page-id]
    [:shape-id schema:page-id]]
   [:map
    [:op [:or [:= :reparent-shape] [:= "reparent-shape"]]]
    [:page-id schema:page-id]
    [:shape-id schema:page-id]
    [:parent-id schema:page-id]
    [:index {:optional true} [:int {:min 0}]]]
   [:map
    [:op [:or [:= :reorder-shape] [:= "reorder-shape"]]]
    [:page-id schema:page-id]
    [:shape-id schema:page-id]
    [:index [:int {:min 0}]]]
   [:map
    [:op [:or [:= :group] [:= "group"]]]
    [:page-id schema:page-id]
    [:shape-ids [:vector {:min 1} [:or ::sm/uuid :string]]]
    [:name {:optional true} [:string {:min 1}]]
    [:ref {:optional true} schema:ref]]
   [:map
    [:op [:or [:= :ungroup] [:= "ungroup"]]]
    [:page-id schema:page-id]
    [:shape-id schema:page-id]]
   [:map
    [:op [:or [:= :clone-shape] [:= "clone-shape"]]]
    [:page-id {:optional true} schema:page-id]
    [:shape-id schema:page-id]
    [:delta-x {:optional true} ::sm/safe-number]
    [:delta-y {:optional true} ::sm/safe-number]
    [:ref {:optional true} schema:ref]]
   [:map
    [:op [:or [:= :set-layout] [:= "set-layout"]]]
    [:page-id {:optional true} schema:page-id]
    [:shape-id schema:page-id]
    [:layout [:or [:enum :flex :grid] [:enum "flex" "grid"]]]
    [:attrs {:optional true} :map]]
   [:map
    [:op [:or [:= :remove-layout] [:= "remove-layout"]]]
    [:page-id {:optional true} schema:page-id]
    [:shape-id schema:page-id]]
   [:map
    [:op [:or [:= :set-child-layout] [:= "set-child-layout"]]]
    [:page-id {:optional true} schema:page-id]
    [:shape-id schema:page-id]
    [:attrs :map]]
   [:map
    [:op [:or [:= :set-grid-cell] [:= "set-grid-cell"]]]
    [:page-id {:optional true} schema:page-id]
    [:shape-id schema:page-id]
    [:row [:int {:min 1}]]
    [:column [:int {:min 1}]]
    [:row-span {:optional true} [:int {:min 1}]]
    [:column-span {:optional true} [:int {:min 1}]]]
   [:map
    [:op [:or [:= :create-component] [:= "create-component"]]]
    [:page-id schema:page-id]
    [:shape-ids [:vector {:min 1} [:or ::sm/uuid :string]]]
    [:name {:optional true} [:string {:min 1}]]
    [:ref {:optional true} schema:ref]]
   [:map
    [:op [:or [:= :instantiate-component] [:= "instantiate-component"]]]
    [:page-id schema:page-id]
    [:component-id schema:page-id]
    [:x ::sm/safe-number]
    [:y ::sm/safe-number]
    [:parent-id {:optional true} schema:page-id]
    [:ref {:optional true} schema:ref]]
   [:map
    [:op [:or [:= :detach-component] [:= "detach-component"]]]
    [:page-id schema:page-id]
    [:shape-id schema:page-id]]
   [:map
    [:op [:or [:= :delete-component] [:= "delete-component"]]]
    [:component-id schema:page-id]]
   [:map
    [:op [:or [:= :add-library-color] [:= "add-library-color"]]]
    [:name [:string {:min 1}]]
    [:color [:string {:min 1}]]
    [:opacity {:optional true} [::sm/number {:min 0 :max 1}]]
    [:ref {:optional true} schema:ref]]
   [:map
    [:op [:or [:= :update-library-color] [:= "update-library-color"]]]
    [:color-id schema:page-id]
    [:attrs :map]]
   [:map
    [:op [:or [:= :delete-library-color] [:= "delete-library-color"]]]
    [:color-id schema:page-id]]
   [:map
    [:op [:or [:= :add-library-typography] [:= "add-library-typography"]]]
    [:name [:string {:min 1}]]
    [:attrs :map]
    [:ref {:optional true} schema:ref]]
   [:map
    [:op [:or [:= :update-library-typography] [:= "update-library-typography"]]]
    [:typography-id schema:page-id]
    [:attrs :map]]
   [:map
    [:op [:or [:= :delete-library-typography] [:= "delete-library-typography"]]]
    [:typography-id schema:page-id]]
   [:map
    [:op [:or [:= :add-token-set] [:= "add-token-set"]]]
    [:name [:string {:min 1}]]
    [:ref {:optional true} schema:ref]]
   [:map
    [:op [:or [:= :add-token] [:= "add-token"]]]
    [:set-id schema:page-id]
    [:name [:string {:min 1}]]
    [:type [:or :keyword :string]]
    [:value ::sm/any]
    [:description {:optional true} :string]
    [:ref {:optional true} schema:ref]]
   [:map
    [:op [:or [:= :add-token-theme] [:= "add-token-theme"]]]
    [:group :string]
    [:name [:string {:min 1}]]
    [:sets {:optional true} [:vector :string]]
    [:ref {:optional true} schema:ref]]
   [:map
    [:op [:or [:= :set-token-set-active] [:= "set-token-set-active"]]]
    [:set-id schema:page-id]
    [:active :boolean]]
   [:map
    [:op [:or [:= :apply-token] [:= "apply-token"]]]
    [:page-id {:optional true} schema:page-id]
    [:shape-id schema:page-id]
    [:token-name [:string {:min 1}]]
    [:properties {:optional true} [:vector [:or :keyword :string]]]]
   [:map
    [:op [:or [:= :regenerate-text-position-data]
          [:= "regenerate-text-position-data"]]]
    [:page-id schema:page-id]]
   [:map
    [:op [:or [:= :reparent-page-shapes] [:= "reparent-page-shapes"]]]
    [:page-id schema:page-id]
    [:parent-id schema:page-id]]
   ;; Open fallback so unknown ops reach the engine and raise :invalid-op.
   [:map
    [:op schema:unknown-op]]])

;; --- HELPERS

(defn- raise-invalid-op!
  [hint]
  (ex/raise :type :validation
            :code :invalid-op
            :hint hint))

(defn- normalize-op
  [op]
  (cond
    (keyword? op) op
    (string? op)  (keyword op)
    :else         nil))

(defn- allocate-refs
  [ops]
  (reduce (fn [refs {:keys [ref]}]
            (if (some? ref)
              (do
                (when-not (and (string? ref) (seq ref))
                  (raise-invalid-op! (str "Invalid ref label: " (pr-str ref))))
                (when (contains? refs ref)
                  (raise-invalid-op! (str "Duplicate ref label: " (pr-str ref))))
                (assoc refs ref (uuid/next)))
              refs))
          {}
          ops))

(defn- resolve-id
  [refs value field]
  (cond
    (uuid? value)
    value

    (and (string? value) (contains? @refs value))
    (get @refs value)

    (string? value)
    (or (uuid/parse* value)
        (raise-invalid-op! (str "Invalid " (name field) ": " (pr-str value))))

    :else
    (raise-invalid-op! (str "Missing or invalid " (name field)))))

(defn- get-page!
  [state page-id]
  (or (get-in state [:pages-index page-id])
      (raise-invalid-op! (str "Unknown page: " (pr-str page-id)))))

(defn- find-page-id-by-shape
  [state shape-id]
  (some (fn [pid]
          (when (contains? (get-in state [:pages-index pid :objects]) shape-id)
            pid))
        (:pages state)))

(defn- op->shape-type
  [op-type]
  (case op-type
    :add-board     :frame
    :add-rectangle :rect
    :add-ellipse   :circle
    :add-text      :text
    :add-path      :path))

(defn- normalize-grow-type
  [value]
  (let [value (if (string? value) (keyword value) value)]
    (if (contains? #{:auto-width :auto-height :fixed} value)
      value
      (raise-invalid-op! (str "Invalid grow-type: " (pr-str value))))))

(defn- number->string
  [value]
  (if (number? value)
    (str value)
    value))

;; --- SERVER-SIDE TEXT POSITION DATA
;;
;; Penpot's canvas renderer paints text shapes from `:position-data`, a list
;; of laid-out line rectangles. Texts created by the MCP API otherwise have
;; content but no position data, so the viewer renders them as empty boxes
;; until a frontend computes it. The helpers below lay out lines with measured
;; advances so server-created texts are visible immediately everywhere.

(def ^:private text-position-style-keys
  [:font-family :font-size :font-weight :font-style :line-height
   :letter-spacing :text-transform :text-decoration :text-align :fills])

(defn- parse-text-number
  [value default]
  (cond
    (number? value) (double value)
    (string? value)
    (or (try
          (parse-double (str/replace (str/trim value) #"(?i)px$" ""))
          (catch Exception _ nil))
        default)
    :else default))

(defn- text-font-size
  [style]
  (max 1.0 (parse-text-number (:font-size style) 14.0)))

(defn- text-bold?
  [style]
  (let [weight (:font-weight style)]
    (or (= weight "bold")
        (= weight "bolder")
        (>= (parse-text-number weight 400.0) 600.0))))

(defn- text-mono?
  [style]
  (boolean (re-find #"(?i)mono" (str (:font-family style)))))

(defn- text-line-height
  [style font-size]
  (let [value (parse-text-number (:line-height style) 1.2)]
    (if (> value 5.0)
      value
      (* font-size value))))

(defn- text-letter-spacing
  [style]
  (parse-text-number (:letter-spacing style) 0.0))

;; Advance widths (in 1/1000 em) for printable ASCII in the bundled
;; Source Sans Pro faces, measured from the shipped TTF files.
(def ^:private text-width-tables
  {:regular
   [202 289 425 497 497 824 609 249 303 303 418 497 249 311 249 350
    497 497 497 497 497 497 497 497 497 497 249 249 497 497 497 425
    847 544 588 571 615 527 494 617 652 263 480 579 486 727 647 664
    576 664 581 534 536 645 515 786 513 476 539 303 350 303 497 500
    542 512 555 456 555 496 292 504 544 246 247 495 255 829 547 542
    555 550 347 419 338 544 467 718 446 467 425 303 241 303 497]
   :semibold
   [205 315 482 513 513 841 639 275 324 324 438 513 275 322 275 344
    513 513 513 513 513 513 513 513 513 513 275 275 513 513 513 444
    875 558 597 576 625 538 510 628 663 282 494 597 502 745 656 674
    592 674 599 545 546 655 536 800 541 501 540 324 344 324 513 500
    549 523 564 462 564 507 317 520 558 262 263 522 271 843 560 549
    564 561 373 431 361 556 495 748 481 495 443 324 255 324 513]
   :bold
   [208 340 536 528 528 857 667 300 344 344 457 528 300 332 300 339
    528 528 528 528 528 528 528 528 528 528 300 300 528 528 528 463
    903 573 605 582 635 548 524 638 674 301 509 614 518 762 665 684
    606 684 616 556 556 665 556 813 567 525 541 344 339 344 528 500
    555 534 573 467 573 518 341 534 571 276 278 548 286 857 572 555
    573 572 398 443 383 568 523 776 514 521 460 344 268 344 528]})

(defn- text-char-width-em
  [ch style]
  (let [code (int ch)
        table (get text-width-tables
                   (let [weight (parse-text-number (:font-weight style) 400.0)]
                     (cond
                       (>= weight 650.0) :bold
                       (>= weight 550.0) :semibold
                       :else             :regular)))]
    (if (and (>= code 32) (<= code 126))
      (/ (double (nth table (- code 32))) 1000.0)
      (cond
        (= ch \space) 0.30
        (or (= ch \i) (= ch \I) (= ch \l) (= ch \1)
            (= ch \.) (= ch \,) (= ch \:) (= ch \;) (= ch \!)) 0.30
        (or (= ch \m) (= ch \M) (= ch \w) (= ch \W)) 0.85
        :else 0.52))))

(defn- measure-text-width
  [text style]
  (let [font-size (text-font-size style)
        spacing   (text-letter-spacing style)
        measured  (if (= "uppercase" (:text-transform style))
                    (str/upper-case text)
                    text)
        letters   (count measured)
        em        (reduce + 0.0 (map #(text-char-width-em % style) measured))]
    (max 1.0 (+ (* em font-size)
                (* spacing (max 0 (dec letters)))))))

(defn- wrap-text-lines
  [text style max-width]
  (if (or (str/blank? text)
          (<= (measure-text-width text style) max-width))
    [text]
    (let [words (str/split (str/trim text) #"\s+")]
      (loop [words words
             line  ""
             lines []]
        (if-let [word (first words)]
          (let [candidate (if (str/blank? line) word (str line " " word))]
            (cond
              (<= (measure-text-width candidate style) max-width)
              (recur (rest words) candidate lines)

              (str/blank? line)
              (recur (rest words) "" (conj lines word))

              :else
              (recur (rest words) word (conj lines line))))
          (if (str/blank? line) lines (conj lines line)))))))

(defn- text-shape-paragraphs
  [shape]
  (let [content    (:content shape)
        defaults   (merge (txt/get-default-text-attrs)
                          (select-keys shape [:fills :font-family :font-size
                                              :font-weight :font-style
                                              :line-height :letter-spacing
                                              :text-transform :text-decoration]))
        paragraphs (filter txt/is-paragraph-node?
                           (tree-seq map? :children content))]
    (mapv (fn [paragraph]
            (let [text-nodes (filter txt/is-text-node? (:children paragraph))
                  text       (apply str (map :text text-nodes))
                  ;; Paragraph attributes are authoritative for alignment and
                  ;; line-height; stale leaf-node values must not override them.
                  style      (merge defaults
                                    (select-keys (first text-nodes)
                                                 text-position-style-keys)
                                    (select-keys paragraph text-position-style-keys))]
              {:text text :style style}))
          paragraphs)))

(defn- normalize-text-content-fonts
  [content]
  (walk/postwalk
   (fn [node]
     (if (and (map? node)
              (or (= "paragraph" (:type node))
                  (and (nil? (:type node)) (string? (:text node)))))
       (assoc node
              :font-id "sourcesanspro"
              :font-family "sourcesanspro"
              :font-variant-id "regular")
       node))
   content))

(defn- normalize-text-content-layout
  [content align vertical-align]
  (walk/postwalk
   (fn [node]
     (cond
       (and (map? node)
            (= "root" (:type node))
            (some? vertical-align))
       (assoc node :vertical-align vertical-align)

       (and (map? node)
            (or (= "paragraph" (:type node))
                (txt/is-text-node? node))
            (some? align))
       (assoc node :text-align align)

       :else node))
   content))

(defn- text-content-vertical-align
  [shape]
  (let [value (or (:vertical-align (:content shape)) "top")]
    (case value
      "middle" "center"
      "center" "center"
      "bottom" "bottom"
      "top"    "top"
      "flex-start" "top"
      "flex-end" "bottom"
      value)))

(defn- compute-text-position-data
  [shape]
  (when (cfh/text-shape? shape)
    (let [shape-x   (double (or (:x shape) 0))
          shape-y   (double (or (:y shape) 0))
          shape-w   (max 1.0 (double (or (:width shape) 1)))
          shape-h   (max 1.0 (double (or (:height shape) 1)))
          vertical  (text-content-vertical-align shape)
          paragraphs (text-shape-paragraphs shape)
          [entries line-index]
          (reduce
           (fn [[entries line-index] {:keys [text style]}]
             (let [font-size (text-font-size style)
                   line-h    (text-line-height style font-size)
                   fills     (or (not-empty (:fills style))
                                 (not-empty (:fills shape))
                                 (txt/get-default-text-fills))
                   align     (:text-align style)
                   lines     (if (str/blank? text)
                               [""]
                               (wrap-text-lines text style shape-w))]
               (reduce
                (fn [[entries index] line]
                  (if (str/blank? line)
                    [entries (inc index)]
                    (let [line-w (min shape-w (max 1.0 (measure-text-width line style)))
                          line-x (case align
                                   "center" (+ shape-x (/ (- shape-w line-w) 2.0))
                                   "right"  (+ shape-x (- shape-w line-w))
                                   (+ shape-x 0.0))
                          base-y (+ (* (inc index) line-h))
                          entry  {:x line-x
                                  :y base-y
                                  :width line-w
                                  :height line-h
                                  :fills fills
                                  :font-family "sourcesanspro"
                                  :font-size (str font-size "px")
                                  :font-weight (str (:font-weight style "400"))
                                  :font-style (str (:font-style style "normal"))
                                  :text-transform (str (:text-transform style "none"))
                                  :text-decoration (str (:text-decoration style "none"))
                                  :text line}]
                      [(conj entries entry) (inc index)])))
                [entries line-index]
                lines)))
           [[] 0]
           paragraphs)
          total-h  (* (max 1 line-index) (if-let [first-entry (first entries)]
                                           (:height first-entry)
                                           (text-line-height {} 14.0)))
          offset-y (case vertical
                     "center" (/ (- shape-h total-h) 2.0)
                     "bottom" (- shape-h total-h)
                     0.0)
          entries  (mapv #(update % :y + shape-y offset-y) entries)]
      entries)))

(defn- normalize-path-content
  [content]
  (mapv (fn [segment]
          (let [segment (walk/keywordize-keys segment)]
            (update segment :command #(if (string? %) (keyword %) %))))
        content))

(defn- default-path-content
  [{:keys [x y width height]}]
  [{:command :move-to :params {:x x :y y}}
   {:command :line-to :params {:x (+ x width) :y (+ y height)}}])

(defn- normalize-keep-aspect-ratio!
  [value]
  (cond
    (nil? value)     true
    (boolean? value) value
    :else
    (raise-invalid-op! (str "Invalid keep-aspect-ratio: " (pr-str value)))))

(defn- get-media!
  [media-lookup media-id]
  (or (when (some? media-lookup)
        (media-lookup media-id))
      (raise-invalid-op! (str "Unknown media: " (pr-str media-id)))))

(defn- build-image-fill
  [media-id media keep-aspect-ratio?]
  (types.fills/create
   {:fill-opacity 1
    :fill-image {:id media-id
                 :width (:width media)
                 :height (:height media)
                 :mtype (:mtype media)
                 :keep-aspect-ratio keep-aspect-ratio?}}))

;; --- LAYOUT OPS
;;
;; Op attrs use the public Penpot layout attribute names (plugin API style)
;; mapped onto the shape keys from app.common.types.shape.layout:
;;   container: :dir -> :layout-flex-dir (flex) / :layout-grid-dir (grid)
;;              :row-gap/:column-gap -> :layout-gap {:row-gap :column-gap}
;;              :padding -> :layout-padding {:p1 :p2 :p3 :p4}
;;              :horizontal-sizing/:vertical-sizing -> :layout-item-h-sizing/v-sizing
;;   child:     :horizontal-sizing/:vertical-sizing -> :layout-item-h-sizing/v-sizing
;;              :top/right/bottom/left-margin -> :layout-item-margin {:m1..:m4}
;;   grid cell: :layout-grid-cells entry with :row :column :row-span
;;              :column-span, position :manual and :shapes [shape-id]

(def ^:private layout-attr-aliases
  {:flex-dir :layout-flex-dir
   :grid-dir :layout-grid-dir
   :wrap :layout-wrap-type
   :wrap-type :layout-wrap-type
   :gap-type :layout-gap-type
   :padding-type :layout-padding-type
   :padding :layout-padding
   :align-items :layout-align-items
   :justify-content :layout-justify-content
   :align-content :layout-align-content
   :justify-items :layout-justify-items
   :rows :layout-grid-rows
   :columns :layout-grid-columns
   :grid-rows :layout-grid-rows
   :grid-columns :layout-grid-columns
   :horizontal-sizing :layout-item-h-sizing
   :vertical-sizing :layout-item-v-sizing
   :h-sizing :layout-item-h-sizing
   :v-sizing :layout-item-v-sizing})

(def ^:private child-layout-attr-aliases
  {:absolute :layout-item-absolute
   :horizontal-sizing :layout-item-h-sizing
   :h-sizing :layout-item-h-sizing
   :vertical-sizing :layout-item-v-sizing
   :v-sizing :layout-item-v-sizing
   :min-width :layout-item-min-w
   :min-w :layout-item-min-w
   :max-width :layout-item-max-w
   :max-w :layout-item-max-w
   :min-height :layout-item-min-h
   :min-h :layout-item-min-h
   :max-height :layout-item-max-h
   :max-h :layout-item-max-h
   :margin :layout-item-margin
   :margin-type :layout-item-margin-type
   :align-self :layout-item-align-self
   :z-index :layout-item-z-index})

(def ^:private margin-side-keys
  {:top-margin :m1
   :right-margin :m2
   :bottom-margin :m3
   :left-margin :m4
   :margin-top :m1
   :margin-right :m2
   :margin-bottom :m3
   :margin-left :m4
   :top :m1
   :right :m2
   :bottom :m3
   :left :m4
   :m1 :m1
   :m2 :m2
   :m3 :m3
   :m4 :m4})

(def ^:private padding-key-aliases
  {:top :p1
   :right :p2
   :bottom :p3
   :left :p4})

(def ^:private layout-key-set
  (conj (set ctl/layout-attrs)
        :layout-item-h-sizing
        :layout-item-v-sizing))

(def ^:private flex-layout-keys
  #{:layout-flex-dir :layout-wrap-type
    :layout-gap :layout-gap-type :layout-padding :layout-padding-type
    :layout-align-items :layout-justify-content :layout-align-content
    :layout-item-h-sizing :layout-item-v-sizing})

(def ^:private grid-layout-keys
  #{:layout-grid-dir :layout-justify-items
    :layout-grid-rows :layout-grid-columns
    :layout-gap :layout-gap-type :layout-padding :layout-padding-type
    :layout-align-items :layout-justify-content :layout-align-content
    :layout-item-h-sizing :layout-item-v-sizing})

(defn- allowed-layout-keys
  [layout]
  (if (= layout :grid) grid-layout-keys flex-layout-keys))

(defn- normalize-attr-keys
  [attrs]
  (into {}
        (map (fn [[k v]]
               [(if (string? k) (keyword k) k) v]))
        attrs))

(defn- enum-attr
  [attr value allowed]
  (let [value (if (string? value) (keyword value) value)]
    (when-not (contains? allowed value)
      (raise-invalid-op! (str "Invalid " (name attr) ": " (pr-str value))))
    value))

(defn- normalize-number!
  [attr value non-negative?]
  (when-not (and (number? value)
                 (not (and non-negative? (neg? value))))
    (raise-invalid-op! (str "Invalid " (name attr) ": " (pr-str value))))
  value)

(defn- normalize-layout-type
  [value]
  (let [value (if (string? value) (keyword value) value)]
    (when-not (contains? ctl/layout-types value)
      (raise-invalid-op! (str "Invalid layout: " (pr-str value))))
    value))

(defn- normalize-grid-index!
  [attr value]
  (when-not (and (integer? value) (>= value 1))
    (raise-invalid-op! (str "Invalid " (name attr) ": " (pr-str value))))
  value)

(defn- validate-grid-cell-bounds!
  [parent row column row-span column-span]
  (let [rows (count (:layout-grid-rows parent))
        cols (count (:layout-grid-columns parent))]
    (when (or (zero? rows) (zero? cols))
      (raise-invalid-op! "Grid layout has no rows or columns"))
    (when (> (+ row row-span -1) rows)
      (raise-invalid-op!
       (str "Grid cell row span out of bounds: rows=" rows)))
    (when (> (+ column column-span -1) cols)
      (raise-invalid-op!
       (str "Grid cell column span out of bounds: columns=" cols)))))

(defn- grid-areas-overlap?
  [row column row-span column-span cell]
  (let [row-end    (+ row row-span)
        column-end (+ column column-span)
        cell-row   (:row cell)
        cell-col   (:column cell)
        cell-row-end (+ cell-row (:row-span cell))
        cell-col-end (+ cell-col (:column-span cell))]
    (and (< row cell-row-end)
         (< cell-row row-end)
         (< column cell-col-end)
         (< cell-col column-end))))

(defn- normalize-gap-map!
  [value]
  (when-not (map? value)
    (raise-invalid-op! (str "Invalid layout-gap: " (pr-str value))))
  (reduce-kv
   (fn [acc k v]
     (let [k (if (string? k) (keyword k) k)]
       (case k
         :row-gap (assoc acc :row-gap (normalize-number! :row-gap v true))
         :column-gap (assoc acc :column-gap (normalize-number! :column-gap v true))
         (raise-invalid-op! (str "Unknown layout-gap attr: " (pr-str k))))))
   {}
   value))

(defn- normalize-padding-map!
  [value]
  (when-not (map? value)
    (raise-invalid-op! (str "Invalid layout-padding: " (pr-str value))))
  (reduce-kv
   (fn [acc k v]
     (let [k (if (string? k) (keyword k) k)
           k (get padding-key-aliases k k)]
       (when-not (contains? #{:p1 :p2 :p3 :p4} k)
         (raise-invalid-op! (str "Unknown layout-padding attr: " (pr-str k))))
       (assoc acc k (normalize-number! k v true))))
   {}
   value))

(defn- normalize-margin-map!
  [value]
  (when-not (map? value)
    (raise-invalid-op! (str "Invalid layout-item-margin: " (pr-str value))))
  (reduce-kv
   (fn [acc k v]
     (let [k (if (string? k) (keyword k) k)
           k (get margin-side-keys k k)]
       (when-not (contains? #{:m1 :m2 :m3 :m4} k)
         (raise-invalid-op! (str "Unknown layout-item-margin attr: " (pr-str k))))
       (assoc acc k (normalize-number! k v false))))
   {}
   value))

(defn- parse-track-string
  [value]
  (cond
    (= value "auto")
    {:type :auto}

    (str/ends-with? value "fr")
    (let [n (parse-double (subs value 0 (- (count value) 2)))]
      (when-not (and n (not (neg? n)))
        (raise-invalid-op! (str "Invalid grid track: " (pr-str value))))
      {:type :flex :value n})

    (str/ends-with? value "px")
    (let [n (parse-double (subs value 0 (- (count value) 2)))]
      (when-not (and n (not (neg? n)))
        (raise-invalid-op! (str "Invalid grid track: " (pr-str value))))
      {:type :fixed :value n})

    (str/ends-with? value "%")
    (let [n (parse-double (subs value 0 (- (count value) 1)))]
      (when-not (and n (not (neg? n)))
        (raise-invalid-op! (str "Invalid grid track: " (pr-str value))))
      {:type :percent :value n})

    :else
    (raise-invalid-op! (str "Invalid grid track: " (pr-str value)))))

(defn- normalize-track!
  [track]
  (cond
    (map? track)
    (let [track (normalize-attr-keys track)
          type  (enum-attr :type (or (:type track) :flex) ctl/grid-track-types)
          value (:value track)]
      (when (some? value)
        (normalize-number! :value value true))
      (cond-> {:type type}
        (some? value) (assoc :value value)))

    (number? track)
    {:type :fixed :value (normalize-number! :value track true)}

    (string? track)
    (parse-track-string track)

    :else
    (raise-invalid-op! (str "Invalid grid track: " (pr-str track)))))

(defn- normalize-tracks!
  [value]
  (when-not (sequential? value)
    (raise-invalid-op! (str "Invalid grid tracks: " (pr-str value))))
  (mapv normalize-track! value))

(defn- normalize-layout-attr-value
  [shape-key value]
  (case shape-key
    :layout-flex-dir        (enum-attr :dir value ctl/flex-direction-types)
    :layout-grid-dir        (enum-attr :dir value ctl/grid-direction-types)
    :layout-wrap-type       (enum-attr :wrap value ctl/wrap-types)
    :layout-gap-type        (enum-attr :gap-type value ctl/gap-types)
    :layout-padding-type    (enum-attr :padding-type value ctl/padding-type)
    :layout-align-items     (enum-attr :align-items value ctl/align-items-types)
    :layout-justify-content (enum-attr :justify-content value ctl/justify-content-types)
    :layout-align-content   (enum-attr :align-content value ctl/align-content-types)
    :layout-justify-items   (enum-attr :justify-items value ctl/justify-items-types)
    :layout-item-h-sizing   (enum-attr :horizontal-sizing value ctl/item-h-sizing-types)
    :layout-item-v-sizing   (enum-attr :vertical-sizing value ctl/item-v-sizing-types)
    :layout-gap             (normalize-gap-map! value)
    :layout-padding         (normalize-padding-map! value)
    (:layout-grid-rows :layout-grid-columns) (normalize-tracks! value)
    value))

(defn- normalize-layout-attrs!
  [layout attrs]
  (when-not (or (nil? attrs) (map? attrs))
    (raise-invalid-op! "set-layout requires an attrs map"))
  (let [attrs (normalize-attr-keys (or attrs {}))]
    (reduce-kv
     (fn [acc attr value]
       (cond
         (contains? #{:layout :layout-grid-cells} attr)
         (raise-invalid-op! (str "Unknown layout attrs: " (pr-str (vec [attr]))))

         (or (= attr :row-gap) (= attr :column-gap))
         (update acc :layout-gap
                 (fn [gap]
                   (assoc (or gap {})
                          attr
                          (normalize-number! attr value true))))

         (= attr :gap)
         (assoc acc :layout-gap (normalize-gap-map! value))

         (= attr :dir)
         (let [allowed (if (= layout :grid)
                         ctl/grid-direction-types
                         ctl/flex-direction-types)
               key     (if (= layout :grid)
                         :layout-grid-dir
                         :layout-flex-dir)]
           (assoc acc key (enum-attr :dir value allowed)))

         (= attr :padding)
         (assoc acc :layout-padding (normalize-padding-map! value))

         (or (contains? layout-attr-aliases attr)
             (contains? ctl/layout-attrs attr)
             (contains? #{:layout-item-h-sizing :layout-item-v-sizing} attr))
         (let [shape-key (get layout-attr-aliases attr attr)]
           (when-not (contains? (allowed-layout-keys layout) shape-key)
             (raise-invalid-op!
              (str "Layout attr " (name shape-key)
                   " is not valid for " (name layout) " layout")))
           (assoc acc shape-key (normalize-layout-attr-value shape-key value)))

         :else
         (raise-invalid-op! (str "Unknown layout attrs: " (pr-str (vec [attr]))))))
     {}
     attrs)))

(defn- normalize-child-attr-value
  [shape-key value]
  (case shape-key
    :layout-item-absolute
    (do
      (when-not (boolean? value)
        (raise-invalid-op! (str "Invalid layout-item-absolute: " (pr-str value))))
      value)

    :layout-item-h-sizing
    (enum-attr :horizontal-sizing value ctl/item-h-sizing-types)

    :layout-item-v-sizing
    (enum-attr :vertical-sizing value ctl/item-v-sizing-types)

    :layout-item-align-self
    (enum-attr :align-self value ctl/item-align-self-types)

    :layout-item-margin-type
    (enum-attr :margin-type value ctl/item-margin-types)

    :layout-item-margin
    (normalize-margin-map! value)

    (:layout-item-min-w :layout-item-max-w :layout-item-min-h :layout-item-max-h)
    (normalize-number! shape-key value true)

    :layout-item-z-index
    (normalize-number! shape-key value false)

    value))

(defn- normalize-child-layout-attrs!
  [attrs]
  (when-not (map? attrs)
    (raise-invalid-op! "set-child-layout requires an attrs map"))
  (let [attrs (normalize-attr-keys attrs)]
    (reduce-kv
     (fn [acc attr value]
       (cond
         (contains? margin-side-keys attr)
         (update acc :layout-item-margin
                 (fn [margin]
                   (assoc (or margin {})
                          (get margin-side-keys attr)
                          (normalize-number! attr value false))))

         (contains? child-layout-attr-aliases attr)
         (let [shape-key (get child-layout-attr-aliases attr)]
           (assoc acc shape-key (normalize-child-attr-value shape-key value)))

         (contains? ctl/layout-child-attrs attr)
         (assoc acc attr (normalize-child-attr-value attr value))

         :else
         (raise-invalid-op!
          (str "Unknown layout child attrs: " (pr-str (vec [attr]))))))
     {}
     attrs)))

(defn- reconcile-grid-cells
  "Seed cells for configured grid tracks and reconcile existing cells when the
  track counts change."
  [shape old-shape]
  (let [old-grid?  (= :grid (:layout old-shape))
        old-rows   (if old-grid? (count (:layout-grid-rows old-shape)) 0)
        old-cols   (if old-grid? (count (:layout-grid-columns old-shape)) 0)
        new-rows   (count (:layout-grid-rows shape))
        new-cols   (count (:layout-grid-columns shape))
        old-cells  (when old-grid? (:layout-grid-cells old-shape))]
    (cond
      (or (zero? new-rows) (zero? new-cols))
      (assoc shape :layout-grid-cells {})

      (or (empty? old-cells) (zero? old-rows) (zero? old-cols))
      (ctl/create-cells shape [1 1 new-cols new-rows])

      :else
      (let [cells
            (into {}
                  (keep (fn [[id cell]]
                          (when (and (<= (:row cell) new-rows)
                                     (<= (:column cell) new-cols))
                            (let [row-span    (min (:row-span cell)
                                                   (inc (- new-rows (:row cell))))
                                  column-span (min (:column-span cell)
                                                   (inc (- new-cols (:column cell))))]
                              [id (assoc cell
                                         :row-span row-span
                                         :column-span column-span)]))))
                  old-cells)
            cell-values (vals cells)
            cells
            (reduce
             (fn [cells [row column]]
               (if (some #(ctl/in-cell? % row column) cell-values)
                 cells
                 (let [id (uuid/next)]
                   (assoc cells id
                          (merge ctl/grid-cell-defaults
                                 {:id id :row row :column column})))))
             cells
             (for [row (range 1 (inc new-rows))
                   column (range 1 (inc new-cols))]
               [row column]))]
        (assoc shape :layout-grid-cells cells)))))

(defn- apply-layout-config
  [shape layout mapped]
  (let [old-layout (:layout shape)
        old-grid? (= :grid old-layout)
        old-dir   (when old-grid? (:layout-grid-dir shape))
        base      (if (= layout (:layout shape))
                    (select-keys shape ctl/layout-attrs)
                    (if (= layout :flex)
                      ctl/initial-flex-layout
                      ctl/initial-grid-layout))
        merged    (merge base mapped)
        merged    (cond-> merged
                    (and (contains? mapped :layout-gap)
                         (map? (:layout-gap base)))
                    (update :layout-gap #(merge (:layout-gap base) %))

                    (and (contains? mapped :layout-padding)
                         (map? (:layout-padding base)))
                    (update :layout-padding #(merge (:layout-padding base) %)))
        merged    (cond-> merged
                    (and (contains? mapped :layout-padding)
                         (not (contains? mapped :layout-padding-type)))
                    (assoc :layout-padding-type
                           (ctl/padding-type-for (:layout-padding merged))))
        configured (select-keys (assoc merged :layout layout) layout-key-set)]
    (if (= layout :grid)
      (let [configured (reconcile-grid-cells configured shape)
            new-dir    (:layout-grid-dir configured)]
        (if (and old-grid? (some? old-dir) (not= old-dir new-dir))
          (ctl/reflow-grid-auto-items-for-direction configured old-dir new-dir)
          configured))
      configured)))

(defn- resolve-shape-page
  [state refs op shape-id]
  (if (some? (:page-id op))
    (resolve-id refs (:page-id op) :page-id)
    (or (find-page-id-by-shape state shape-id)
        (raise-invalid-op! (str "Unknown shape: " (pr-str (:shape-id op)))))))

(defn- build-shape
  [type op id parent-id frame-id]
  (let [{:keys [x y width height name fills]} op
        content (when (= type :path)
                  (let [content (:content op)]
                    (if (some? content)
                      (normalize-path-content content)
                      (default-path-content op))))
        props   (cond-> {:id id
                         :type type
                         :x x
                         :y y
                         :width width
                         :height height
                         :parent-id parent-id
                         :frame-id frame-id}
                  (some? name) (assoc :name name)
                  (and (some? fills) (not= type :text)) (assoc :fills fills)
                  (some? content) (assoc :content content)
                  (= type :text) (assoc :grow-type
                                        (normalize-grow-type
                                         (or (:grow-type op) "fixed"))))
        shape   (cts/setup-shape props)]
    (if (= type :text)
      (let [styles (cond-> {:fills (if (some? (:fills op))
                                     (:fills op)
                                     (txt/get-default-text-fills))}
                     (some? (:font-size op))
                     (assoc :font-size (number->string (:font-size op)))
                     (some? (:font-family op))
                     (assoc :font-family (:font-family op))
                     ;; Server-side font resolution is not available; the
                     ;; default font-id/font-variant-id stay unchanged.
                     (some? (:font-weight op))
                     (assoc :font-weight (number->string (:font-weight op)))
                     (some? (:align op))
                     (assoc :text-align (:align op))
                     (some? (:vertical-align op))
                     (assoc :vertical-align (:vertical-align op))
                     (some? (:line-height op))
                     (assoc :line-height (number->string (:line-height op)))
                     (some? (:letter-spacing op))
                     (assoc :letter-spacing (number->string (:letter-spacing op)))
                     (some? (:text-transform op))
                     (assoc :text-transform (:text-transform op))
                     (some? (:text-decoration op))
                     (assoc :text-decoration (:text-decoration op)))]
        (let [shape (-> shape
                        (update :content txt/change-text (:text op) styles)
                        (update :content normalize-text-content-fonts)
                        (update :content normalize-text-content-layout
                                (:align op) (:vertical-align op))
                        (dissoc :position-data))]
          (assoc shape :position-data (compute-text-position-data shape))))
      shape)))

(defn- resolve-parent
  [objects refs op]
  (let [parent-id (if (some? (:parent-id op))
                    (resolve-id refs (:parent-id op) :parent-id)
                    uuid/zero)
        parent    (or (get objects parent-id)
                      (raise-invalid-op! (str "Unknown parent: " (pr-str (:parent-id op)))))
        frame-id  (if (cfh/frame-shape? parent)
                    parent-id
                    (or (:frame-id parent) uuid/zero))]
    [parent-id frame-id]))

(def ^:private allowed-update-attrs
  #{:name :x :y :width :height :rotation :opacity :hidden :blocked :blend-mode
    :fills :strokes :shadows :blur :border-radius
    :border-radius-top-left :border-radius-top-right
    :border-radius-bottom-right :border-radius-bottom-left
    :constraints-horizontal :constraints-vertical :grow-type :characters
    :font-size :font-family :font-weight :font-id :font-variant-id :font-style
    :align :vertical-align :line-height :letter-spacing :text-transform
    :text-decoration})

(def ^:private geometry-attrs
  #{:x :y :width :height :rotation})

(def ^:private derived-geometry-attrs
  #{:x :y :width :height :rotation :selrect :points :transform
    :transform-inverse :grow-type :position-data :content})

(def ^:private text-style-attrs
  #{:font-size :font-family :font-weight :font-id :font-variant-id :font-style
    :align :vertical-align :line-height :letter-spacing :text-transform
    :text-decoration})

(defn- validate-update-attrs!
  [attrs]
  (when-not (map? attrs)
    (raise-invalid-op! "update-shape requires an attrs map"))
  (let [unknown (remove allowed-update-attrs (keys attrs))]
    (when (seq unknown)
      (raise-invalid-op! (str "Unknown shape attrs: " (pr-str (vec unknown))))))
  (doseq [attr geometry-attrs
          :when (contains? attrs attr)]
    (let [value (get attrs attr)]
      (when-not (number? value)
        (raise-invalid-op! (str "Invalid " (name attr) ": " (pr-str value))))))
  attrs)

(defn- validate-text-attrs!
  [shape attrs]
  (when-not (cfh/text-shape? shape)
    (let [offending (filter #(contains? attrs %) (conj text-style-attrs :characters))]
      (when (seq offending)
        (raise-invalid-op!
         (str "Text-only attrs require a text shape: " (pr-str (vec offending))))))))

(defn- get-shape!
  [objects shape-id]
  (when (= shape-id uuid/zero)
    (raise-invalid-op! "Cannot operate on the page root"))
  (or (get objects shape-id)
      (raise-invalid-op! (str "Unknown shape: " (pr-str shape-id)))))

(defn- unapply-token-attrs
  "Compute the shape's `:applied-tokens` after directly setting `attrs`.
  Returns `{:value <applied-tokens-or-nil>}` when something changed, or nil."
  [shape attrs]
  (let [applied (:applied-tokens shape)]
    (when (seq applied)
      (let [attr-keys    (reduce (fn [acc attr]
                                   (into acc
                                         (case attr
                                           :border-radius [:r1 :r2 :r3 :r4]
                                           :shadows       [:shadow]
                                           :align         [:text-align]
                                           [attr])))
                                 []
                                 (keys attrs))
            token-attrs  (reduce (fn [acc attr]
                                   (into acc
                                         (or (cto/shape-attr->token-attrs attr)
                                             #{})))
                                 #{}
                                 attr-keys)
            token-attrs  (into #{} (filter #(contains? applied %)) token-attrs)]
        (when (seq token-attrs)
          {:value (not-empty (apply dissoc applied token-attrs))})))))

(defn- normalize-update-attrs
  [attrs]
  (reduce-kv
   (fn [acc attr value]
     (case attr
       :shadows
       (assoc acc :shadow value)

       :border-radius
       (assoc acc :r1 value :r2 value :r3 value :r4 value)

       :border-radius-top-left
       (assoc acc :r1 value)

       :border-radius-top-right
       (assoc acc :r2 value)

       :border-radius-bottom-right
       (assoc acc :r3 value)

       :border-radius-bottom-left
       (assoc acc :r4 value)

       :constraints-horizontal
       (assoc acc :constraints-h (if (string? value) (keyword value) value))

       :constraints-vertical
       (assoc acc :constraints-v (if (string? value) (keyword value) value))

       :blend-mode
       (assoc acc :blend-mode (if (string? value) (keyword value) value))

       :grow-type
       (assoc acc :grow-type (normalize-grow-type value))

       (assoc acc attr value)))
   {}
   attrs))

(defn- normalize-text-styles
  [attrs include-fills?]
  (let [allowed (cond-> text-style-attrs
                  include-fills? (conj :fills))]
    (reduce-kv
     (fn [acc attr value]
       (let [attr  (if (= attr :align) :text-align attr)
             value (if (and (number? value)
                            (contains? #{:font-size :font-weight :line-height
                                         :letter-spacing}
                                       attr))
                     (str value)
                     value)]
         (assoc acc attr value)))
     {}
     (select-keys attrs allowed))))

(defn- apply-text-styles
  [shape styles]
  (let [root-attrs (select-keys styles [:vertical-align])
        para-attrs (select-keys styles [:text-align :line-height])
        node-attrs (select-keys styles [:font-size :font-family :font-weight
                                        :font-id :font-variant-id :font-style
                                        :line-height :letter-spacing
                                        :text-transform :text-decoration
                                        :text-align :fills])
        node-pred  (fn [node]
                     (or (txt/is-text-node? node)
                         (txt/is-paragraph-node? node)))]
    (cond-> shape
      (seq root-attrs)
      (txt/update-text-content txt/is-root-node? d/txt-merge root-attrs)

      (seq para-attrs)
      (txt/update-text-content txt/is-paragraph-node? d/txt-merge para-attrs)

      (seq node-attrs)
      (txt/update-text-content node-pred d/txt-merge node-attrs))))

(defn- apply-modifier-step
  [modifiers shape step]
  (if (ctm/empty? step)
    [modifiers shape]
    [(ctm/add-modifiers modifiers step)
     (gsh/transform-shape shape step)]))

(defn- build-geometry-modifiers
  [shape attrs]
  (let [[resize-mods resized-shape]
        (reduce
         (fn [[modifiers shape] attr]
           (if (contains? attrs attr)
             (apply-modifier-step
              modifiers shape
              (ctm/change-dimensions-modifiers shape attr (get attrs attr)))
             [modifiers shape]))
         [(ctm/empty) shape]
         [:width :height])

        [modifiers rotated-shape]
        (if (contains? attrs :rotation)
          (let [center (gsh/shape->center resized-shape)
                delta  (- (:rotation attrs) (or (:rotation resized-shape) 0))]
            (apply-modifier-step
             resize-mods resized-shape
             (ctm/rotation-modifiers resized-shape center delta)))
          [resize-mods resized-shape])]
    (if (or (contains? attrs :x) (contains? attrs :y))
      (let [bounds (or (gsh/bounding-box rotated-shape)
                       (:selrect rotated-shape))
            cur-x  (:x bounds)
            cur-y  (:y bounds)
            dx     (- (get attrs :x cur-x) cur-x)
            dy     (- (get attrs :y cur-y) cur-y)]
        (ctm/add-modifiers modifiers (ctm/move-modifiers dx dy)))
      modifiers)))

(defn- apply-geometry-update
  [changes shape-id attrs]
  (let [objects    (cb/lookup-objects changes)
        shape      (get objects shape-id)
        modifiers  (build-geometry-modifiers shape attrs)
        modif-tree (gm/set-objects-modifiers {shape-id {:modifiers modifiers}}
                                             objects)
        ids        (->> (keys modif-tree)
                        (remove #(= % uuid/zero))
                        vec)
        changes    (reduce
                    (fn [changes id]
                      (let [modifiers (get-in modif-tree [id :modifiers])]
                        (cb/update-shapes changes [id]
                                          (fn [shape]
                                            (gsh/transform-shape shape modifiers))
                                          {:attrs derived-geometry-attrs})))
                    changes
                    ids)]
    (cb/resize-parents changes ids)))

(defn- apply-text-update
  [changes shape-id attrs include-fills?]
  (let [objects     (cb/lookup-objects changes)
        shape       (get objects shape-id)
        content     (:content shape)
        text        (get attrs :characters)
        styles      (normalize-text-styles attrs include-fills?)
        _           (when (and (contains? attrs :characters)
                               (not (string? text)))
                      (raise-invalid-op!
                       (str "Invalid characters: " (pr-str text))))
        new-content (cond-> content
                      (some? text) (txt/change-text text)
                      (seq styles) (as-> c
                                         (-> {:content c}
                                             (apply-text-styles styles)
                                             :content)))]
    (if (contains? attrs :characters)
      (-> changes
          (cb/set-text-content shape-id new-content content)
          (cb/apply-changes-local))
      (cb/update-shapes changes [shape-id]
                        (fn [shape]
                          (assoc shape :content
                                 (-> {:content (:content shape)}
                                     (apply-text-styles styles)
                                     :content)))
                        {:attrs #{:content}}))))

(defn- mount-page
  [changes page]
  (if (= (::cb/page-id (meta changes)) (:id page))
    changes
    (let [changes (-> changes
                      (cb/with-page page)
                      (cb/with-objects (:objects page)))]
      ;; with-objects resets the local application cursor to 0, which would
      ;; replay earlier pages' changes onto this page's local objects.
      (vary-meta changes assoc ::cb/applied-changes-count
                 (count (:redo-changes changes))))))

(defn- update-state-objects
  [state page-id changes]
  (if-let [objects (get-in (meta changes) [::cb/file-data :pages-index uuid/zero :objects])]
    (assoc-in state [:pages-index page-id :objects] objects)
    state))

(defn- append-op-changes
  "Append changes built in an isolated builder to the accumulated changes,
  keeping the mounted page metadata and local objects cursor in sync with
  the builder's result."
  [changes other]
  (let [other-meta (meta other)
        file-data  (::cb/file-data other-meta)
        changes    (cb/concat-changes changes other)]
    (if (some? file-data)
      (let [page-id (::cb/page-id other-meta)
            page    (::cb/page other-meta)
            page?   (contains? other-meta ::cb/page)]
        (vary-meta changes
                   (fn [m]
                     (cond-> (assoc m
                                    ::cb/file-data file-data
                                    ::cb/applied-changes-count (count (:redo-changes changes)))
                       (some? page-id) (assoc ::cb/page-id page-id)
                       (nil? page-id)  (dissoc ::cb/page-id)
                       (and page? (some? page)) (assoc ::cb/page page)
                       (not (and page? (some? page))) (dissoc ::cb/page)))))
      changes)))

(defn- sync-local-data
  [data state]
  (assoc data
         :pages (vec (:pages state))
         :pages-index (:pages-index state)))

(defn- apply-local-changes
  [data changes]
  (cfc/process-changes data (:redo-changes changes)))

(defn- current-libraries
  [libraries file-id local-data]
  (let [libs @libraries]
    (assoc libs
           file-id
           (assoc (get libs file-id)
                  :id file-id
                  :data local-data))))

(defn- mark-affected!
  [affected page-id objects shape-id]
  (when (and (some? page-id) (contains? objects shape-id))
    (vswap! affected
            update
            page-id
            (fnil into #{})
            (conj (set (cfh/get-parent-ids objects shape-id)) shape-id))))

(defn- reflow-changes
  [changes objects affected-container-ids]
  (let [layout-ids (->> affected-container-ids
                        (filter #(contains? objects %))
                        (filter #(ctl/any-layout? (get objects %)))
                        vec)
        grid-ids   (filterv #(ctl/grid-layout? (get objects %)) layout-ids)]
    (if (empty? layout-ids)
      changes
      (let [changes    (if (seq grid-ids)
                         (-> changes
                             (cb/update-shapes grid-ids ctl/assign-cells
                                               {:with-objects? true})
                             (cb/reorder-grid-children grid-ids))
                         changes)
            objects    (cb/lookup-objects changes)
            modif-tree (into {}
                             (map (fn [id]
                                    [id {:modifiers (ctm/reflow-modifiers)}]))
                             layout-ids)
            modif-tree (gm/set-objects-modifiers modif-tree objects)
            ids        (->> (keys modif-tree)
                            (remove #(= % uuid/zero))
                            (filter #(contains? objects %))
                            vec)
            changes    (reduce
                        (fn [changes id]
                          (let [modifiers (get-in modif-tree [id :modifiers])]
                            (cb/update-shapes changes [id]
                                              (fn [shape]
                                                (gsh/transform-shape shape modifiers))
                                              {:attrs derived-geometry-attrs})))
                        changes
                        ids)]
        (if (seq ids)
          (cb/resize-parents changes ids)
          changes)))))

(defn- build-changes
  [file ops refs libraries media-lookup]
  (let [refs      (atom refs)
        local-lib (atom (mcp.libraries/current-file-data file))
        state     {:pages (vec (get-in file [:data :pages]))
                   :pages-index (get-in file [:data :pages-index])}
        affected  (volatile! {})]
    (loop [idx      0
           remaining ops
           changes  (cb/empty-changes)
           state    state
           results  []]
      (if-let [op (first remaining)]
        (do
          (when-not (map? op)
            (raise-invalid-op! "Each design op must be a map"))
          (let [op-type (normalize-op (:op op))
                op-name (some-> op-type clojure.core/name)
                ref     (:ref op)]
            (when-not op-type
              (raise-invalid-op! (str "Invalid op: " (pr-str (:op op)))))

            (case op-type
              :add-page
              (let [name (:name op)]
                (when-not (and (string? name) (seq name))
                  (raise-invalid-op! "add-page requires :name"))
                (let [id   (or (get @refs ref) (uuid/next))
                      page (ctp/make-empty-page {:id id :name name})]
                  (recur (inc idx)
                         (rest remaining)
                         (cb/add-empty-page changes id name)
                         (-> state
                             (update :pages conj id)
                             (assoc-in [:pages-index id] page))
                         (conj results (cond-> {:index idx :op op-name :id id}
                                         (some? ref) (assoc :ref ref))))))

              :rename-page
              (let [page-id (resolve-id refs (:page-id op) :page-id)
                    page    (get-page! state page-id)
                    name    (:name op)]
                (when-not (and (string? name) (seq name))
                  (raise-invalid-op! "rename-page requires :name"))
                (recur (inc idx)
                       (rest remaining)
                       (cb/mod-page changes page {:name name})
                       (assoc-in state [:pages-index page-id :name] name)
                       (conj results {:index idx :op op-name :id page-id})))

              :reorder-page
              (let [page-id    (resolve-id refs (:page-id op) :page-id)
                    _          (get-page! state page-id)
                    index      (:index op)
                    pages      (:pages state)
                    prev-index (first (keep-indexed (fn [i pid]
                                                      (when (= pid page-id) i))
                                                    pages))]
                (when-not (and (integer? index)
                               (<= 0 index)
                               (< index (count pages)))
                  (raise-invalid-op! (str "Invalid page index: " (pr-str index))))
                ;; cb/move-page uses insert-at-index (split before removal)
                ;; semantics; adjust forward moves so :index is the final
                ;; position in the pages vector.
                (let [change-index (if (> index prev-index) (inc index) index)
                      others       (vec (remove #{page-id} pages))
                      new-pages    (into (vec (take index others))
                                         (concat [page-id] (drop index others)))]
                  (recur (inc idx)
                         (rest remaining)
                         (cb/move-page changes page-id change-index prev-index)
                         (assoc state :pages new-pages)
                         (conj results {:index idx :op op-name :id page-id}))))

              :delete-page
              (let [page-id (resolve-id refs (:page-id op) :page-id)
                    page    (get-page! state page-id)]
                (recur (inc idx)
                       (rest remaining)
                       (cb/del-page changes page)
                       (-> state
                           (update :pages (fn [pages] (filterv #(not= % page-id) pages)))
                           (update :pages-index dissoc page-id))
                       (conj results {:index idx :op op-name :id page-id})))

              (:add-board :add-rectangle :add-ellipse :add-text :add-path)
              (let [page-id (resolve-id refs (:page-id op) :page-id)
                    page    (get-page! state page-id)
                    changes (mount-page changes page)
                    objects (get-in (meta changes)
                                    [::cb/file-data :pages-index uuid/zero :objects])
                    [parent-id frame-id] (resolve-parent objects refs op)
                    _       (mark-affected! affected page-id objects parent-id)
                    id      (or (get @refs ref) (uuid/next))
                    shape   (build-shape (op->shape-type op-type) op
                                         id parent-id frame-id)
                    changes (cb/add-object changes shape)
                    state   (update-state-objects state page-id changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results (cond-> {:index idx :op op-name :id id}
                                       (some? ref) (assoc :ref ref)))))

              :add-svg
              (let [page-id (resolve-id refs (:page-id op) :page-id)
                    page    (get-page! state page-id)
                    changes (mount-page changes page)
                    objects (get-in (meta changes)
                                    [::cb/file-data :pages-index uuid/zero :objects])
                    [parent-id frame-id] (resolve-parent objects refs op)
                    _       (mark-affected! affected page-id objects parent-id)
                    id      (or (get @refs ref) (uuid/next))
                    svg-data (mcp.svg/parse-svg (or (:name op) "SVG") (:svg op))
                    [root-shape children]
                    (try
                      (sb/create-svg-shapes id svg-data
                                            {:x (or (:x op) 0)
                                             :y (or (:y op) 0)}
                                            objects frame-id parent-id #{} false)
                      (catch Exception e
                        (if (= :validation (:type (ex-data e)))
                          (throw e)
                          (raise-invalid-op! (str "Malformed SVG: " (ex-message e))))))
                    added-ids (->> (cons root-shape children)
                                   (map :id)
                                   reverse
                                   vec)
                    changes (reduce cb/add-object
                                    (cb/add-object changes root-shape)
                                    children)
                    changes (cb/resize-parents changes added-ids)
                    state   (update-state-objects state page-id changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results (cond-> {:index idx :op op-name :id (:id root-shape)}
                                       (some? ref) (assoc :ref ref)))))

              :add-image
              (let [page-id   (resolve-id refs (:page-id op) :page-id)
                    page      (get-page! state page-id)
                    media-id  (resolve-id refs (:media-id op) :media-id)
                    media     (get-media! media-lookup media-id)
                    keep-ar?  (normalize-keep-aspect-ratio!
                               (:keep-aspect-ratio op))
                    fills     (build-image-fill media-id media keep-ar?)
                    changes   (mount-page changes page)
                    objects   (get-in (meta changes)
                                      [::cb/file-data :pages-index uuid/zero :objects])
                    [parent-id frame-id] (resolve-parent objects refs op)
                    _         (mark-affected! affected page-id objects parent-id)
                    id        (or (get @refs ref) (uuid/next))
                    shape     (build-shape :rect (assoc op :fills fills)
                                           id parent-id frame-id)
                    changes   (cb/add-object changes shape)
                    state     (update-state-objects state page-id changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results (cond-> {:index idx :op op-name :id id}
                                       (some? ref) (assoc :ref ref)))))

              :set-image-fill
              (let [shape-id  (resolve-id refs (:shape-id op) :shape-id)
                    page-id   (resolve-shape-page state refs op shape-id)
                    page      (get-page! state page-id)
                    media-id  (resolve-id refs (:media-id op) :media-id)
                    media     (get-media! media-lookup media-id)
                    keep-ar?  (normalize-keep-aspect-ratio!
                               (:keep-aspect-ratio op))
                    fills     (build-image-fill media-id media keep-ar?)
                    changes   (mount-page changes page)
                    objects   (get-in (meta changes)
                                      [::cb/file-data :pages-index uuid/zero :objects])
                    _         (get-shape! objects shape-id)
                    _         (mark-affected! affected page-id objects shape-id)
                    changes   (cb/update-shapes changes [shape-id]
                                                (fn [shape]
                                                  (assoc shape :fills fills))
                                                {:attrs #{:fills}})
                    state     (update-state-objects state page-id changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results {:index idx :op op-name :id shape-id})))

              :update-shape
              (let [shape-id (resolve-id refs (:shape-id op) :shape-id)
                    page-id  (if (some? (:page-id op))
                               (resolve-id refs (:page-id op) :page-id)
                               (or (find-page-id-by-shape state shape-id)
                                   (raise-invalid-op!
                                    (str "Unknown shape: " (pr-str (:shape-id op))))))
                    page     (get-page! state page-id)
                    changes  (mount-page changes page)
                    objects  (get-in (meta changes)
                                     [::cb/file-data :pages-index uuid/zero :objects])
                    shape    (get-shape! objects shape-id)
                    _        (mark-affected! affected page-id objects shape-id)
                    attrs    (validate-update-attrs! (:attrs op))
                    _        (validate-text-attrs! shape attrs)
                    geometry (some #(contains? attrs %) geometry-attrs)
                    changes  (if geometry
                               (apply-geometry-update changes shape-id attrs)
                               changes)
                    text-fills? (and (cfh/text-shape? shape)
                                     (contains? attrs :fills))
                    text?    (or (contains? attrs :characters)
                                 text-fills?
                                 (some #(contains? attrs %) text-style-attrs))
                    changes  (if text?
                               (apply-text-update changes shape-id attrs text-fills?)
                               changes)
                    other    (apply dissoc attrs
                                    (cond-> (concat [:x :y :width :height :rotation
                                                     :characters]
                                                    text-style-attrs)
                                      text-fills? (conj :fills)))
                    changes  (if (seq other)
                               (let [mapped (normalize-update-attrs other)]
                                 (cb/update-shapes changes [shape-id]
                                                   (fn [shape]
                                                     (merge shape mapped))
                                                   {:attrs (set (keys mapped))}))
                               changes)
                    unapplied (unapply-token-attrs shape attrs)
                    changes  (if unapplied
                               (let [applied' (:value unapplied)]
                                 (cb/update-shapes
                                  changes [shape-id]
                                  (fn [shape]
                                    (if (some? applied')
                                      (assoc shape :applied-tokens applied')
                                      (dissoc shape :applied-tokens)))
                                  {:attrs #{:applied-tokens}}))
                               changes)
                    changes  (if (cfh/text-shape? shape)
                               (if-let [updated (get (cb/lookup-objects changes) shape-id)]
                                 (cb/update-shapes
                                  changes [shape-id]
                                  (fn [shape]
                                    (assoc shape :position-data
                                           (compute-text-position-data shape)))
                                  {:attrs #{:position-data}})
                                 changes)
                               changes)
                    state    (update-state-objects state page-id changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results {:index idx :op op-name :id shape-id})))

              :delete-shape
              (let [page-id  (resolve-id refs (:page-id op) :page-id)
                    page     (get-page! state page-id)
                    changes  (mount-page changes page)
                    objects  (get-in (meta changes)
                                     [::cb/file-data :pages-index uuid/zero :objects])
                    shape-id (resolve-id refs (:shape-id op) :shape-id)
                    _        (get-shape! objects shape-id)
                    _        (mark-affected! affected page-id objects shape-id)
                    parents  (vec (cfh/get-parent-ids objects shape-id))
                    changes  (-> changes
                                 (cb/remove-objects [shape-id])
                                 (cb/resize-parents parents))
                    state    (update-state-objects state page-id changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results {:index idx :op op-name :id shape-id})))

              :reparent-page-shapes
              (let [page-id   (resolve-id refs (:page-id op) :page-id)
                    page      (get-page! state page-id)
                    changes   (mount-page changes page)
                    objects   (get-in (meta changes)
                                      [::cb/file-data :pages-index uuid/zero :objects])
                    parent-id (resolve-id refs (:parent-id op) :parent-id)
                    parent    (get-shape! objects parent-id)
                    _         (when-not (cfh/frame-shape? parent)
                                (raise-invalid-op!
                                 "reparent-page-shapes parent must be a board/frame"))
                    shape-ids (->> objects
                                   (keep (fn [[id shape]]
                                           (when (and (not= id parent-id)
                                                      (= uuid/zero (:parent-id shape)))
                                             id)))
                                   vec)
                    shapes    (mapv #(get objects %) shape-ids)
                    _         (mark-affected! affected page-id objects parent-id)
                    _         (doseq [shape-id shape-ids]
                                (mark-affected! affected page-id objects shape-id))
                    changes   (if (seq shapes)
                                (cb/change-parent changes parent-id shapes nil)
                                changes)
                    state     (update-state-objects state page-id changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results {:index idx :op op-name :id page-id
                                      :reparented (count shapes)})))

              :reparent-shape
              (let [page-id   (resolve-id refs (:page-id op) :page-id)
                    page      (get-page! state page-id)
                    changes   (mount-page changes page)
                    objects   (get-in (meta changes)
                                      [::cb/file-data :pages-index uuid/zero :objects])
                    shape-id  (resolve-id refs (:shape-id op) :shape-id)
                    shape     (get-shape! objects shape-id)
                    parent-id (resolve-id refs (:parent-id op) :parent-id)
                    _         (when-not (contains? objects parent-id)
                                (raise-invalid-op!
                                 (str "Unknown parent: " (pr-str (:parent-id op)))))
                    _         (when (or (= parent-id shape-id)
                                        (some #{parent-id}
                                              (cfh/get-children-ids objects shape-id)))
                                (raise-invalid-op!
                                 "Cannot reparent a shape into itself"))
                    _         (mark-affected! affected page-id objects shape-id)
                    _         (mark-affected! affected page-id objects parent-id)
                    changes   (cb/change-parent changes parent-id [shape]
                                                (:index op))
                    state     (update-state-objects state page-id changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results {:index idx :op op-name :id shape-id})))

              :reorder-shape
              (let [page-id   (resolve-id refs (:page-id op) :page-id)
                    page      (get-page! state page-id)
                    changes   (mount-page changes page)
                    objects   (get-in (meta changes)
                                      [::cb/file-data :pages-index uuid/zero :objects])
                    shape-id  (resolve-id refs (:shape-id op) :shape-id)
                    shape     (get-shape! objects shape-id)
                    _         (mark-affected! affected page-id objects shape-id)
                    parent-id (:parent-id shape)
                    changes   (cb/change-parent changes parent-id [shape]
                                                (:index op))
                    state     (update-state-objects state page-id changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results {:index idx :op op-name :id shape-id})))

              :group
              (let [page-id   (resolve-id refs (:page-id op) :page-id)
                    page      (get-page! state page-id)
                    changes   (mount-page changes page)
                    objects   (get-in (meta changes)
                                      [::cb/file-data :pages-index uuid/zero :objects])
                    shape-ids (mapv #(resolve-id refs % :shape-ids) (:shape-ids op))
                    _         (doseq [shape-id shape-ids]
                                (get-shape! objects shape-id))
                    _         (when (empty? shape-ids)
                                (raise-invalid-op! "group requires at least one shape"))
                    cleaned   (cfh/clean-loops objects shape-ids)
                    shapes    (mapv #(get objects %) cleaned)
                    _         (when (some #(ctn/has-any-copy-parent? objects %) shapes)
                                (raise-invalid-op!
                                 "Cannot group shapes inside a component copy"))
                    _         (when (some ctk/is-variant? shapes)
                                (raise-invalid-op! "Cannot group variant shapes"))
                    shapes    (groups/shapes-for-grouping objects (map :id shapes))
                    _         (when (empty? shapes)
                                (raise-invalid-op! "group requires at least one shape"))
                    parents   (into #{} (map :parent-id) shapes)
                    frames    (into #{} (map :frame-id) shapes)
                    _         (when (or (not= 1 (count parents))
                                        (not= 1 (count frames)))
                                (raise-invalid-op!
                                 "group requires shapes with a common parent"))
                    _         (doseq [parent-id parents]
                                (mark-affected! affected page-id objects parent-id))
                    group-id  (or (get @refs ref) (uuid/next))
                    gname     (or (:name op) "Group")
                    [group op-changes]
                    (groups/prepare-create-group
                     (cb/empty-changes) group-id objects page-id shapes gname false)
                    changes   (append-op-changes changes op-changes)
                    state     (update-state-objects state page-id changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results (cond-> {:index idx :op op-name :id (:id group)}
                                       (some? ref) (assoc :ref ref)))))

              :clone-shape
              (let [shape-id     (resolve-id refs (:shape-id op) :shape-id)
                    page-id      (resolve-shape-page state refs op shape-id)
                    page         (get-page! state page-id)
                    changes      (mount-page changes page)
                    objects      (get-in (meta changes)
                                         [::cb/file-data :pages-index uuid/zero :objects])
                    shape        (get-shape! objects shape-id)
                    _            (mark-affected! affected page-id objects (:parent-id shape))
                    delta        (gpt/point (or (:delta-x op) 0)
                                            (or (:delta-y op) 0))
                    ids          #{shape-id}
                    library-data (assoc (:data file) :id (:id file))
                    op-changes   (-> (cb/empty-changes)
                                     (cll/generate-duplicate-changes
                                      objects (assoc page :objects objects)
                                      ids delta @libraries library-data (:id file))
                                     (cll/generate-duplicate-changes-update-indices
                                      objects ids))
                    new-id       (some (fn [{:keys [type old-id obj]}]
                                         (when (and (= :add-obj type)
                                                    (= shape-id old-id))
                                           (:id obj)))
                                       (:redo-changes op-changes))
                    _            (when (and (some? ref) (some? new-id))
                                   (swap! refs assoc ref new-id))
                    changes      (append-op-changes changes op-changes)
                    state        (update-state-objects state page-id changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results (cond-> {:index idx :op op-name :id new-id}
                                       (some? ref) (assoc :ref ref)))))

              :ungroup
              (let [page-id  (resolve-id refs (:page-id op) :page-id)
                    page     (get-page! state page-id)
                    changes  (mount-page changes page)
                    objects  (get-in (meta changes)
                                     [::cb/file-data :pages-index uuid/zero :objects])
                    shape-id (resolve-id refs (:shape-id op) :shape-id)
                    shape    (get-shape! objects shape-id)
                    _        (when (ctn/has-any-copy-parent? objects shape)
                               (raise-invalid-op!
                                "Cannot ungroup shapes inside a component copy"))
                    _        (when (ctk/instance-head? shape)
                               (raise-invalid-op!
                                "Cannot ungroup a component instance"))
                    _        (when (ctk/is-variant-container? shape)
                               (raise-invalid-op!
                                "Cannot ungroup a variant container"))
                    _        (mark-affected! affected page-id objects shape-id)
                    op-changes
                    (cond
                      (or (cfh/group-shape? shape) (cfh/bool-shape? shape))
                      (groups/remove-group-changes nil page-id shape objects)

                      (cfh/frame-shape? shape)
                      (groups/remove-frame-changes nil page-id shape objects)

                      :else
                      (raise-invalid-op!
                       (str "Cannot ungroup shape of type: " (pr-str (:type shape)))))
                    op-changes
                    (cond-> op-changes
                      (ctl/grid-layout? objects (:parent-id shape))
                      (cb/update-shapes [(:parent-id shape)] ctl/assign-cells
                                        {:with-objects? true}))
                    changes  (append-op-changes changes op-changes)
                    state    (update-state-objects state page-id changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results {:index idx :op op-name :id shape-id})))

              :set-layout
              (let [shape-id (resolve-id refs (:shape-id op) :shape-id)
                    page-id  (resolve-shape-page state refs op shape-id)
                    page     (get-page! state page-id)
                    changes  (mount-page changes page)
                    objects  (get-in (meta changes)
                                     [::cb/file-data :pages-index uuid/zero :objects])
                    shape    (get-shape! objects shape-id)
                    _        (when-not (cfh/frame-shape? shape)
                               (raise-invalid-op!
                                "set-layout requires a frame or board"))
                    _        (mark-affected! affected page-id objects shape-id)
                    layout   (normalize-layout-type (:layout op))
                    mapped   (normalize-layout-attrs! layout (:attrs op))
                    changes  (cb/update-shapes
                              changes
                              [shape-id]
                              (fn [shape]
                                (let [configured (apply-layout-config shape layout mapped)]
                                  (-> (apply dissoc shape ctl/layout-attrs)
                                      (merge configured))))
                              {:attrs (conj (set ctl/layout-attrs)
                                            :layout-item-h-sizing
                                            :layout-item-v-sizing)})
                    state    (update-state-objects state page-id changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results {:index idx :op op-name :id shape-id})))

              :remove-layout
              (let [shape-id (resolve-id refs (:shape-id op) :shape-id)
                    page-id  (resolve-shape-page state refs op shape-id)
                    page     (get-page! state page-id)
                    changes  (mount-page changes page)
                    objects  (get-in (meta changes)
                                     [::cb/file-data :pages-index uuid/zero :objects])
                    _        (get-shape! objects shape-id)
                    _        (mark-affected! affected page-id objects shape-id)
                    changes  (cb/update-shapes
                              changes
                              [shape-id]
                              (fn [shape]
                                (-> shape
                                    ctl/remove-layout-container-data
                                    (dissoc :layout-grid-cells)))
                              {:attrs (set ctl/layout-attrs)})
                    state    (update-state-objects state page-id changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results {:index idx :op op-name :id shape-id})))

              :set-child-layout
              (let [shape-id (resolve-id refs (:shape-id op) :shape-id)
                    page-id  (resolve-shape-page state refs op shape-id)
                    page     (get-page! state page-id)
                    changes  (mount-page changes page)
                    objects  (get-in (meta changes)
                                     [::cb/file-data :pages-index uuid/zero :objects])
                    _        (get-shape! objects shape-id)
                    _        (mark-affected! affected page-id objects shape-id)
                    mapped   (normalize-child-layout-attrs! (:attrs op))
                    changes  (cb/update-shapes
                              changes
                              [shape-id]
                              (fn [shape]
                                (let [mapped (cond-> mapped
                                               (contains? mapped :layout-item-margin)
                                               (update :layout-item-margin
                                                       #(merge (:layout-item-margin shape) %)))
                                      mapped (cond-> mapped
                                               (and (contains? mapped :layout-item-margin)
                                                    (not (contains? mapped :layout-item-margin-type)))
                                               (assoc :layout-item-margin-type
                                                      (ctl/margin-type-for
                                                       (:layout-item-margin mapped))))]
                                  (merge shape mapped)))
                              {:attrs (conj (set (keys mapped))
                                            :layout-item-margin-type)})
                    state    (update-state-objects state page-id changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results {:index idx :op op-name :id shape-id})))

              :set-grid-cell
              (let [shape-id    (resolve-id refs (:shape-id op) :shape-id)
                    page-id     (resolve-shape-page state refs op shape-id)
                    page        (get-page! state page-id)
                    changes     (mount-page changes page)
                    objects     (get-in (meta changes)
                                        [::cb/file-data :pages-index uuid/zero :objects])
                    shape       (get-shape! objects shape-id)
                    _           (mark-affected! affected page-id objects shape-id)
                    parent-id   (:parent-id shape)
                    parent      (get objects parent-id)
                    _           (when-not (ctl/grid-layout? parent)
                                  (raise-invalid-op!
                                   "set-grid-cell requires a grid layout parent"))
                    row         (normalize-grid-index! :row (:row op))
                    column      (normalize-grid-index! :column (:column op))
                    row-span    (normalize-grid-index! :row-span (or (:row-span op) 1))
                    column-span (normalize-grid-index! :column-span (or (:column-span op) 1))
                    _           (validate-grid-cell-bounds! parent row column row-span column-span)
                    changes     (cb/update-shapes
                                 changes
                                 [parent-id]
                                 (fn [parent]
                                   (let [target-cell (ctl/get-cell-by-position parent row column)
                                         overlapping (->> (:layout-grid-cells parent)
                                                          vals
                                                          (remove #(= (:id %) (:id target-cell)))
                                                          (filter #(grid-areas-overlap?
                                                                    row column row-span column-span %)))]
                                     (when (some #(seq (:shapes %)) overlapping)
                                       (raise-invalid-op!
                                        "Grid cell placement overlaps occupied cells"))
                                     (if (some? target-cell)
                                       (let [parent (if (or (not= (:row target-cell) row)
                                                            (not= (:column target-cell) column)
                                                            (not= (:row-span target-cell) row-span)
                                                            (not= (:column-span target-cell) column-span))
                                                      (ctl/resize-cell-area
                                                       parent
                                                       (:row target-cell)
                                                       (:column target-cell)
                                                       row column row-span column-span)
                                                      parent)
                                             parent (ctl/free-cell-shapes parent [shape-id])
                                             cells  (vec (ctl/get-cells parent {:sort? true}))
                                             target (ctl/get-cell-by-position parent row column)
                                             target-idx (first
                                                         (keep-indexed
                                                          (fn [idx cell]
                                                            (when (= (:id cell) (:id target))
                                                              idx))
                                                          cells))
                                             cells-after (when (some? target-idx)
                                                           (drop (inc target-idx) cells))]
                                         (when (and (seq (:shapes target))
                                                    (not (some (comp empty? :shapes) cells-after)))
                                           (raise-invalid-op!
                                            "Cannot place shape in grid cell: no free cell to relocate the occupant"))
                                         (let [parent (ctl/push-into-cell parent
                                                                          [shape-id]
                                                                          row column)
                                               target (ctl/get-cell-by-position parent row column)]
                                           (when (nil? target)
                                             (raise-invalid-op!
                                              "Cannot place shape in grid cell"))
                                           (let [parent (update-in parent
                                                                   [:layout-grid-cells (:id target)]
                                                                   merge
                                                                   {:row row
                                                                    :column column
                                                                    :row-span row-span
                                                                    :column-span column-span
                                                                    :position :manual
                                                                    :shapes [shape-id]})]
                                             (when (seq (ctl/overlapping-cells parent))
                                               (raise-invalid-op!
                                                "Grid cell placement would overlap another cell"))
                                             parent)))
                                       (let [parent (ctl/free-cell-shapes parent [shape-id])
                                             overlapping (filter #(grid-areas-overlap?
                                                                   row column row-span column-span %)
                                                                 (vals (:layout-grid-cells parent)))
                                             _ (when (seq overlapping)
                                                 (raise-invalid-op!
                                                  "Grid cell placement overlaps another cell"))
                                             cell-id (uuid/next)
                                             cell    (merge ctl/grid-cell-defaults
                                                            {:id cell-id
                                                             :row row
                                                             :column column
                                                             :row-span row-span
                                                             :column-span column-span
                                                             :position :manual
                                                             :shapes [shape-id]})]
                                         (assoc-in parent
                                                   [:layout-grid-cells cell-id]
                                                   cell)))))
                                 {:attrs #{:layout-grid-cells}})
                    state       (update-state-objects state page-id changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results {:index idx :op op-name :id shape-id})))

              :create-component
              (let [page-id   (resolve-id refs (:page-id op) :page-id)
                    _         (get-page! state page-id)
                    objects   (get-in state [:pages-index page-id :objects])
                    shape-ids (mapv #(resolve-id refs % :shape-ids) (:shape-ids op))
                    _         (when (empty? shape-ids)
                                (raise-invalid-op!
                                 "create-component requires at least one shape"))
                    shapes    (mapv #(get-shape! objects %) shape-ids)
                    _         (doseq [shape shapes]
                                (when-not (ctn/valid-shape-for-component? objects shape)
                                  (raise-invalid-op!
                                   (str "Shape cannot be used in a component: "
                                        (pr-str (:id shape))))))
                    shapes    (mapv #(get objects %)
                                    (cfh/clean-loops objects shape-ids))
                    local-data (sync-local-data @local-lib state)
                    result    (mcp.libraries/create-component-changes
                               (:id file) page-id objects shapes (:name op))
                    op-changes (:changes result)
                    new-local (apply-local-changes local-data op-changes)
                    _         (reset! local-lib new-local)
                    _         (doseq [shape shapes]
                                (mark-affected! affected page-id objects
                                                (:parent-id shape)))
                    _         (when (some? ref)
                                (swap! refs assoc ref (:component-id result)))
                    changes   (append-op-changes changes op-changes)
                    state     (assoc state :pages-index (:pages-index new-local))]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results
                             (cond-> {:index idx
                                      :op op-name
                                      :id (:component-id result)
                                      :root-id (:root-id result)}
                               (some? ref) (assoc :ref ref)))))

              :instantiate-component
              (let [page-id      (resolve-id refs (:page-id op) :page-id)
                    page         (get-page! state page-id)
                    component-id (resolve-id refs (:component-id op) :component-id)
                    parent-id    (when (some? (:parent-id op))
                                   (resolve-id refs (:parent-id op) :parent-id))
                    changes      (mount-page changes page)
                    objects      (get-in (meta changes)
                                         [::cb/file-data :pages-index uuid/zero :objects])
                    local-data   (sync-local-data @local-lib state)
                    libs         (current-libraries libraries (:id file) local-data)
                    result       (mcp.libraries/instantiate-component-changes
                                  changes
                                  page-id
                                  (assoc page :objects objects)
                                  objects
                                  libs
                                  component-id
                                  (gpt/point (:x op) (:y op))
                                  parent-id)
                    new-shape    (:new-shape result)
                    new-id       (:id new-shape)
                    changes      (:changes result)
                    _            (when (some? ref)
                                   (swap! refs assoc ref new-id))
                    _            (mark-affected! affected page-id objects
                                                 (or parent-id (:parent-id new-shape)))
                    state        (update-state-objects state page-id changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results
                             (cond-> {:index idx :op op-name :id new-id}
                               (some? ref) (assoc :ref ref)))))

              :detach-component
              (let [page-id    (resolve-id refs (:page-id op) :page-id)
                    page       (get-page! state page-id)
                    changes    (mount-page changes page)
                    objects    (get-in (meta changes)
                                       [::cb/file-data :pages-index uuid/zero :objects])
                    shape-id   (resolve-id refs (:shape-id op) :shape-id)
                    shape      (get-shape! objects shape-id)
                    _          (mark-affected! affected page-id objects
                                               (:parent-id shape))
                    local-data (sync-local-data @local-lib state)
                    libs       (current-libraries libraries (:id file) local-data)
                    op-changes (mcp.libraries/detach-component-changes
                                (cb/empty-changes) shape-id local-data page-id libs)
                    changes    (append-op-changes changes op-changes)
                    state      (update-state-objects state page-id changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results {:index idx :op op-name :id shape-id})))

              :delete-component
              (let [component-id (resolve-id refs (:component-id op) :component-id)
                    local-data   (sync-local-data @local-lib state)
                    component    (or (ctkl/get-component local-data component-id)
                                     (raise-invalid-op!
                                      (str "Unknown component: "
                                           (pr-str (:component-id op)))))
                    main-page    (:main-instance-page component)
                    main-id      (:main-instance-id component)
                    op-changes   (mcp.libraries/delete-component-changes
                                  (cb/empty-changes)
                                  local-data
                                  component-id
                                  main-page)
                    new-local    (apply-local-changes local-data op-changes)
                    _            (reset! local-lib new-local)
                    changes      (append-op-changes changes op-changes)
                    state        (assoc state :pages-index (:pages-index new-local))
                    objects      (get-in state [:pages-index main-page :objects])
                    _            (when (and (some? main-page)
                                            (contains? objects main-id))
                                   (mark-affected! affected main-page objects main-id))]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results {:index idx :op op-name :id component-id})))

              :add-library-color
              (let [local-data (sync-local-data @local-lib state)
                    color-id   (or (get @refs ref) (uuid/next))
                    color      (mcp.libraries/build-color color-id op)
                    op-changes (mcp.libraries/add-color-changes
                                (cb/empty-changes) local-data color)
                    new-local  (apply-local-changes local-data op-changes)
                    _          (reset! local-lib new-local)
                    changes    (append-op-changes changes op-changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results
                             (cond-> {:index idx :op op-name :id color-id}
                               (some? ref) (assoc :ref ref)))))

              :update-library-color
              (let [color-id   (resolve-id refs (:color-id op) :color-id)
                    local-data (sync-local-data @local-lib state)
                    current    (or (get-in local-data [:colors color-id])
                                   (raise-invalid-op!
                                    (str "Unknown library color: "
                                         (pr-str (:color-id op)))))
                    color      (mcp.libraries/update-color-map current op)
                    op-changes (mcp.libraries/update-color-changes
                                (cb/empty-changes) local-data color)
                    new-local  (apply-local-changes local-data op-changes)
                    _          (reset! local-lib new-local)
                    changes    (append-op-changes changes op-changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results {:index idx :op op-name :id color-id})))

              :delete-library-color
              (let [color-id   (resolve-id refs (:color-id op) :color-id)
                    local-data (sync-local-data @local-lib state)
                    _          (or (get-in local-data [:colors color-id])
                                   (raise-invalid-op!
                                    (str "Unknown library color: "
                                         (pr-str (:color-id op)))))
                    op-changes (mcp.libraries/delete-color-changes
                                (cb/empty-changes) local-data color-id)
                    new-local  (apply-local-changes local-data op-changes)
                    _          (reset! local-lib new-local)
                    changes    (append-op-changes changes op-changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results {:index idx :op op-name :id color-id})))

              :add-library-typography
              (let [local-data (sync-local-data @local-lib state)
                    typo-id    (or (get @refs ref) (uuid/next))
                    typography (mcp.libraries/build-typography
                                typo-id (:name op) (:attrs op))
                    op-changes (mcp.libraries/add-typography-changes
                                (cb/empty-changes) local-data typography)
                    new-local  (apply-local-changes local-data op-changes)
                    _          (reset! local-lib new-local)
                    changes    (append-op-changes changes op-changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results
                             (cond-> {:index idx :op op-name :id typo-id}
                               (some? ref) (assoc :ref ref)))))

              :update-library-typography
              (let [typo-id    (resolve-id refs (:typography-id op) :typography-id)
                    local-data (sync-local-data @local-lib state)
                    current    (or (get-in local-data [:typographies typo-id])
                                   (raise-invalid-op!
                                    (str "Unknown library typography: "
                                         (pr-str (:typography-id op)))))
                    typography (mcp.libraries/update-typography-map current (:attrs op))
                    op-changes (mcp.libraries/update-typography-changes
                                (cb/empty-changes) local-data typography)
                    new-local  (apply-local-changes local-data op-changes)
                    _          (reset! local-lib new-local)
                    changes    (append-op-changes changes op-changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results {:index idx :op op-name :id typo-id})))

              :delete-library-typography
              (let [typo-id    (resolve-id refs (:typography-id op) :typography-id)
                    local-data (sync-local-data @local-lib state)
                    _          (or (get-in local-data [:typographies typo-id])
                                   (raise-invalid-op!
                                    (str "Unknown library typography: "
                                         (pr-str (:typography-id op)))))
                    op-changes (mcp.libraries/delete-typography-changes
                                (cb/empty-changes) local-data typo-id)
                    new-local  (apply-local-changes local-data op-changes)
                    _          (reset! local-lib new-local)
                    changes    (append-op-changes changes op-changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results {:index idx :op op-name :id typo-id})))

              :add-token-set
              (let [local-data (sync-local-data @local-lib state)
                    set-id     (or (get @refs ref) (uuid/next))
                    result     (mcp.tokens/add-token-set local-data
                                                         set-id
                                                         (:name op))
                    _          (reset! local-lib (:local-data result))
                    changes    (append-op-changes changes (:changes result))]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results (cond-> {:index idx :op op-name :id set-id}
                                       (some? ref) (assoc :ref ref)))))

              :add-token
              (let [local-data (sync-local-data @local-lib state)
                    set-id     (resolve-id refs (:set-id op) :set-id)
                    token-id   (or (get @refs ref) (uuid/next))
                    result     (mcp.tokens/add-token local-data set-id token-id op)
                    _          (reset! local-lib (:local-data result))
                    changes    (append-op-changes changes (:changes result))]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results (cond-> {:index idx :op op-name :id token-id}
                                       (some? ref) (assoc :ref ref)))))

              :add-token-theme
              (let [local-data (sync-local-data @local-lib state)
                    theme-id   (or (get @refs ref) (uuid/next))
                    result     (mcp.tokens/add-token-theme local-data
                                                           theme-id
                                                           op)
                    _          (reset! local-lib (:local-data result))
                    changes    (append-op-changes changes (:changes result))]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results (cond-> {:index idx :op op-name :id theme-id}
                                       (some? ref) (assoc :ref ref)))))

              :set-token-set-active
              (let [local-data (sync-local-data @local-lib state)
                    set-id     (resolve-id refs (:set-id op) :set-id)
                    result     (mcp.tokens/set-token-set-active local-data
                                                                set-id
                                                                (:active op))
                    _          (reset! local-lib (:local-data result))
                    changes    (append-op-changes changes (:changes result))]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results {:index idx :op op-name :id set-id})))

              :apply-token
              (let [shape-id   (resolve-id refs (:shape-id op) :shape-id)
                    page-id    (resolve-shape-page state refs op shape-id)
                    page       (get-page! state page-id)
                    changes    (mount-page changes page)
                    objects    (get-in (meta changes)
                                       [::cb/file-data :pages-index uuid/zero :objects])
                    shape      (get-shape! objects shape-id)
                    _          (mark-affected! affected page-id objects shape-id)
                    local-data (sync-local-data @local-lib state)
                    result     (mcp.tokens/apply-token local-data shape
                                                       (:token-name op)
                                                       (:properties op)
                                                       objects)
                    changes    (cb/update-shapes changes [shape-id]
                                                 (fn [_] (:shape result)))
                    changes    (if (seq (:geometry result))
                                 (apply-geometry-update changes shape-id
                                                        (:geometry result))
                                 changes)
                    state      (update-state-objects state page-id changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results {:index idx :op op-name :id shape-id})))

              :regenerate-text-position-data
              (let [page-id    (resolve-id refs (:page-id op) :page-id)
                    page       (get-page! state page-id)
                    changes    (mount-page changes page)
                    objects    (get-in (meta changes)
                                       [::cb/file-data :pages-index uuid/zero :objects])
                    text-ids   (->> objects
                                    (keep (fn [[id shape]]
                                            (when (cfh/text-shape? shape) id)))
                                    vec)
                    changes    (if (seq text-ids)
                                 (cb/update-shapes
                                  changes text-ids
                                  (fn [shape]
                                    (let [shape (if (some? (:content shape))
                                                  (update shape :content
                                                          normalize-text-content-fonts)
                                                  shape)]
                                      (assoc shape :position-data
                                             (compute-text-position-data shape))))
                                  {:attrs #{:position-data :content}})
                                 changes)
                    state      (update-state-objects state page-id changes)]
                (recur (inc idx)
                       (rest remaining)
                       changes
                       state
                       (conj results {:index idx :op op-name :id page-id
                                      :updated (count text-ids)})))

              (raise-invalid-op! (str "Unknown design op: " (pr-str (:op op)))))))
        (let [changes (reduce
                       (fn [changes [page-id ids]]
                         (if (contains? (:pages-index state) page-id)
                           (let [page    (get-page! state page-id)
                                 changes (mount-page changes page)
                                 objects (cb/lookup-objects changes)]
                             (reflow-changes changes objects ids))
                           changes))
                       changes
                       @affected)]
          {:changes changes
           :results results})))))

;; --- PUBLIC API

(defn apply-ops!
  "Apply a batch of design ops to a file inside the caller's transaction.
  Returns `{:revn <new revn> :results [...]}`."
  [{:keys [::db/conn] :as cfg}
   {:keys [file-id profile-id ops expected-revn session-id]}]
  (files/check-edition-permissions! conn profile-id file-id)
  (db/xact-lock! conn file-id)

  (let [file (bfc/get-file cfg file-id :lock-for-update? true :realize? true)]

    (when (and (some? expected-revn)
               (not= expected-revn (:revn file)))
      (ex/raise :type :validation
                :code :revn-conflict
                :hint "The expected revision number does not match the stored version."
                :context {:expected-revn expected-revn
                          :stored-revn (:revn file)}))

    (let [ops             (vec (or ops []))
          _               (when (empty? ops)
                            (raise-invalid-op! "ops must contain at least one op"))
          refs            (allocate-refs ops)
          libraries       (delay (mcp.libraries/load-libraries cfg file))
          media-lookup    (fn [media-id]
                            (or (get-in file [:data :media media-id])
                                (db/get* conn :file-media-object
                                         {:id media-id :file-id file-id})))
          {:keys [changes results]} (build-changes file ops refs libraries
                                                   media-lookup)
          result          (files-update/apply-changes!
                           cfg {:id file-id
                                :profile-id profile-id
                                :changes (:redo-changes changes)
                                :features (:features file)
                                :session-id session-id})]
      {:revn (:revn result)
       :results results})))
