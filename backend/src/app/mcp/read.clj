;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns app.mcp.read
  (:require
   [app.binfile.common :as bfc]
   [app.common.exceptions :as ex]
   [app.common.files.helpers :as cfh]
   [app.common.types.text :as txt]
   [app.common.types.tokens-lib :as ctob]
   [app.common.uuid :as uuid]
   [app.rpc.commands.files :as files]))

(def ^:private default-depth 5)
(def ^:private default-max-nodes 250)

;; --- HELPERS

(defn- parse-id
  [value field]
  (cond
    (uuid? value)
    value

    (string? value)
    (or (uuid/parse* value)
        (ex/raise :type :validation
                  :code :invalid-id
                  :hint (str "Invalid " (name field))))

    :else
    (ex/raise :type :validation
              :code :invalid-id
              :hint (str "Missing or invalid " (name field)))))

(defn load-file!
  [cfg file-id profile-id]
  (files/check-read-permissions! cfg profile-id file-id)
  (bfc/get-file cfg file-id :realize? true))

(defn- page-summaries
  [data]
  (let [pages-index (:pages-index data)]
    (mapv (fn [page-id]
            (let [page (get pages-index page-id)]
              {:id (str (:id page))
               :name (:name page)}))
          (:pages data))))

(defn locate-anchor
  "Resolve the page objects and root shape id for the requested anchor.
  Returns nil when neither page-id nor node-id is given."
  [file page-id node-id]
  (let [data        (:data file)
        pages-index (:pages-index data)]
    (cond
      (some? node-id)
      (let [page-id (or page-id
                        (some (fn [pid]
                                (when (contains? (get-in pages-index [pid :objects]) node-id)
                                  pid))
                              (:pages data)))]
        (when-not (and page-id
                       (contains? (get-in pages-index [page-id :objects]) node-id))
          (ex/raise :type :not-found
                    :code :object-not-found
                    :hint "shape not found"))
        {:objects (get-in pages-index [page-id :objects])
         :root-id node-id})

      (some? page-id)
      (do
        (when-not (contains? pages-index page-id)
          (ex/raise :type :not-found
                    :code :object-not-found
                    :hint "page not found"))
        {:objects (get-in pages-index [page-id :objects])
         :root-id uuid/zero})

      :else
      nil)))

(defn- shape-bounds
  [shape]
  (let [selrect (:selrect shape)]
    {:x      (or (:x shape) (:x selrect) 0)
     :y      (or (:y shape) (:y selrect) 0)
     :width  (or (:width shape) (:width selrect) 0)
     :height (or (:height shape) (:height selrect) 0)}))

(defn- base-node
  [shape]
  (let [shape-id  (:id shape)
        parent-id (:parent-id shape)]
    (cond-> {:id (str shape-id)
             :type (:type shape)
             :name (:name shape)
             :bounds (shape-bounds shape)}
      (and (some? parent-id) (not= parent-id shape-id))
      (assoc :parent-id (str parent-id)))))

(defn- text-node-info
  [shape]
  (when-let [content (:content shape)]
    (let [nodes  (txt/node-seq content)
          styles (reduce (fn [acc node]
                           (merge acc (select-keys node [:fills :font-size
                                                         :font-family :font-weight])))
                         {}
                         nodes)]
      {:characters  (txt/content->text content)
       :font-size   (:font-size styles)
       :font-family (:font-family styles)
       :font-weight (:font-weight styles)
       :grow-type   (:grow-type shape)
       :fills       (:fills styles)})))

(defn- rich-node
  [node shape]
  (let [text-info (when (cfh/text-shape? shape) (text-node-info shape))
        fills     (or (:fills shape) (:fills text-info))
        radius    (when (some #(and (number? %) (pos? %))
                              [(:r1 shape) (:r2 shape) (:r3 shape) (:r4 shape)])
                    (select-keys shape [:r1 :r2 :r3 :r4]))
        layout    (:layout shape)
        tokens    (:applied-tokens shape)]
    (cond-> (assoc node
                   :fills    (or fills [])
                   :strokes  (or (:strokes shape) [])
                   :opacity  (or (:opacity shape) 1)
                   :hidden   (boolean (:hidden shape))
                   :blocked  (boolean (:blocked shape))
                   :rotation (or (:rotation shape) 0))
      (some? radius)
      (assoc :radius radius)

      (some? text-info)
      (assoc :text (dissoc text-info :fills))

      (some? layout)
      (assoc :layout {:type layout})

      (seq tokens)
      (assoc :tokens tokens)

      (some? (:component-id shape))
      (assoc :component-id (str (:component-id shape))))))

(defn- make-node
  [shape rich?]
  (let [node (base-node shape)]
    (if rich?
      (rich-node node shape)
      node)))

(defn- serialize-tree
  [objects root-id {:keys [depth max-nodes]} rich?]
  (let [depth     (or depth default-depth)
        max-nodes (or max-nodes default-max-nodes)
        state     (atom {:remaining  max-nodes
                         :truncated? false
                         :omitted    []})]
    (letfn [(mark-omitted!
              [ids]
              (when (seq ids)
                (swap! state assoc :truncated? true)
                (swap! state update :omitted into (map str) ids)))

            (walk
              [id level visited]
              (let [shape (get objects id)
                    node  (make-node shape rich?)]
                (swap! state update :remaining dec)
                (if (< level depth)
                  (let [children (vec (:shapes shape))]
                    (if (seq children)
                      (let [child-nodes
                            (loop [remaining children
                                   acc       []]
                              (if-let [cid (first remaining)]
                                (cond
                                  (or (contains? visited cid)
                                      (not (contains? objects cid)))
                                  (recur (rest remaining) acc)

                                  (pos? (:remaining @state))
                                  (recur (rest remaining)
                                         (conj acc (walk cid (inc level)
                                                         (conj visited cid))))

                                  :else
                                  (do
                                    (mark-omitted! [cid])
                                    (recur (rest remaining) acc)))
                                acc))]
                        (cond-> node
                          (seq child-nodes) (assoc :children child-nodes)))
                      node))
                  (do
                    (mark-omitted! (:shapes shape))
                    node))))]
      (let [node (walk root-id 0 #{root-id})]
        {:node        node
         :truncated   (:truncated? @state)
         :omitted-ids (:omitted @state)}))))

;; --- PUBLIC API

(defn metadata
  "Return the page list and, when anchored, a sparse outline tree."
  [cfg {:keys [file-id profile-id page-id node-id depth max-nodes]}]
  (let [file    (load-file! cfg file-id profile-id)
        data    (:data file)
        pages   (page-summaries data)
        page-id (some-> page-id (parse-id :page-id))
        node-id (some-> node-id (parse-id :node-id))
        anchor  (locate-anchor file page-id node-id)]
    (if-let [{:keys [objects root-id]} anchor]
      (let [{:keys [node truncated omitted-ids]}
            (serialize-tree objects root-id
                            {:depth depth :max-nodes max-nodes}
                            false)]
        {:revn        (:revn file)
         :file-name   (:name file)
         :pages       pages
         :tree        node
         :truncated   truncated
         :omitted-ids omitted-ids})
      {:revn        (:revn file)
       :file-name   (:name file)
       :pages       pages
       :tree        nil
       :truncated   false
       :omitted-ids []})))

(defn design-context
  "Return a rich subtree anchored at a page or a node."
  [cfg {:keys [file-id profile-id page-id node-id depth max-nodes]}]
  (let [page-id (some-> page-id (parse-id :page-id))
        node-id (some-> node-id (parse-id :node-id))
        file    (load-file! cfg file-id profile-id)]
    (when (and (nil? page-id) (nil? node-id))
      (ex/raise :type :validation
                :code :missing-anchor
                :hint "design-context requires page-id or node-id"))
    (let [{:keys [objects root-id]} (locate-anchor file page-id node-id)
          {:keys [node truncated omitted-ids]}
          (serialize-tree objects root-id
                          {:depth depth :max-nodes max-nodes}
                          true)]
      {:revn        (:revn file)
       :node        node
       :truncated   truncated
       :omitted-ids omitted-ids})))

(defn token-defs
  "Return the token sets, themes and tokens of a file as plain maps."
  [cfg {:keys [file-id profile-id]}]
  (let [file      (load-file! cfg file-id profile-id)
        lib       (get-in file [:data :tokens-lib])
        sets-data (when lib (vec (ctob/get-sets lib)))
        sets      (if lib
                    (mapv (fn [token-set]
                            (let [set-id (ctob/get-id token-set)]
                              {:id          (str set-id)
                               :name        (ctob/get-name token-set)
                               :description (ctob/get-description token-set)
                               :token-names (vec (sort (keys (ctob/get-tokens lib set-id))))}))
                          sets-data)
                    [])
        themes    (if lib
                    (mapv (fn [theme]
                            {:id          (str (:id theme))
                             :name        (:name theme)
                             :group       (:group theme)
                             :description (:description theme)
                             :sets        (vec (sort (:sets theme)))})
                          (ctob/get-themes-no-hidden lib))
                    [])
        tokens    (if lib
                    (vec (mapcat (fn [token-set]
                                   (let [set-id   (ctob/get-id token-set)
                                         set-name (ctob/get-name token-set)]
                                     (for [[_ token] (ctob/get-tokens lib set-id)]
                                       {:id          (str (ctob/get-id token))
                                        :name        (ctob/get-name token)
                                        :type        (:type token)
                                        :value       (:value token)
                                        :description (ctob/get-description token)
                                        :set-id      (str set-id)
                                        :set-name    set-name})))
                                 sets-data))
                    [])]
    {:revn   (:revn file)
     :sets   sets
     :themes themes
     :tokens tokens}))
