;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns app.mcp.libraries
  (:require
   [app.binfile.common :as bfc]
   [app.common.exceptions :as ex]
   [app.common.files.changes-builder :as cb]
   [app.common.files.helpers :as cfh]
   [app.common.files.shapes-helpers :as cfsh]
   [app.common.logic.libraries :as cll]
   [app.common.path-names :as cpn]
   [app.common.types.color :as ctc]
   [app.common.types.components-list :as ctkl]
   [app.common.types.typography :as ctt]
   [app.common.uuid :as uuid]
   [app.db :as db]))

;; --- HELPERS

(defn- raise-invalid-op!
  [hint]
  (ex/raise :type :validation
            :code :invalid-op
            :hint hint))

(defn current-file-data
  "Return the file data map of `file`, ensuring it carries its :id."
  [{:keys [id] :as file}]
  (let [data (:data file)]
    (cond-> data
      (nil? (:id data)) (assoc :id id))))

(defn load-libraries
  "Load the current file and every linked library into a map keyed by file id.
  Values are full file maps with realized `:data`."
  [{:keys [::db/conn] :as cfg} file]
  (let [file-id (:id file)
        entry   (fn [file-map id]
                  (let [file-map (if (= id (:id file-map))
                                   file-map
                                   (assoc file-map :id id))]
                    [id (assoc-in file-map [:data :id]
                                  (or (get-in file-map [:data :id]) id))]))
        libs    (bfc/get-file-libraries conn file-id)]
    (reduce
     (fn [acc {:keys [id]}]
       (let [lib (bfc/get-file cfg id :migrate? false :realize? true)]
         (assoc acc id (second (entry lib id)))))
     {file-id (second (entry file file-id))}
     libs)))

(defn locate-component
  "Find a non-deleted component by id in the current file or any library.
  Returns `[library-id component]` or nil."
  [libraries component-id]
  (some (fn [[library-id library]]
          (when-let [component (ctkl/get-component (:data library) component-id)]
            [library-id component]))
        libraries))

;; --- COMPONENT OPS

(defn create-component-changes
  "Build the changes that convert `shapes` into a new component in the
  current file. Returns `{:root-id :component-id :changes}`."
  [file-id page-id objects shapes name]
  (let [[root component-id changes]
        (cll/generate-add-component (cb/empty-changes)
                                    shapes
                                    objects
                                    page-id
                                    file-id
                                    cfsh/prepare-create-artboard-from-selection)
        root-id (:id root)
        changes (if (some? name)
                  (let [[path cname] (cpn/split-group-name name)
                        changes      (cb/update-shapes changes
                                                       [root-id]
                                                       #(assoc % :name name)
                                                       {:attrs #{:name}})]
                    (update changes :redo-changes conj
                            {:type :mod-component
                             :id component-id
                             :name cname
                             :path path}))
                  changes)]
    {:root-id root-id
     :component-id component-id
     :changes changes}))

(defn instantiate-component-changes
  "Build the changes that create a new instance of the component with
  `component-id` on the given page. Returns `{:new-shape :changes}`."
  [changes _page-id page objects libraries component-id position parent-id]
  (let [[library-id _] (locate-component libraries component-id)
        _              (when-not library-id
                         (raise-invalid-op!
                          (str "Unknown component: " (pr-str component-id))))
        [parent-id frame-id]
        (if (some? parent-id)
          (let [parent (or (get objects parent-id)
                           (raise-invalid-op!
                            (str "Unknown parent: " (pr-str parent-id))))]
            [(:id parent)
             (if (cfh/frame-shape? parent)
               (:id parent)
               (or (:frame-id parent) uuid/zero))])
          [nil nil])
        [new-shape changes]
        (cll/generate-instantiate-component
         changes objects library-id component-id position page libraries
         nil parent-id frame-id {} {})]
    {:new-shape new-shape
     :changes changes}))

(defn detach-component-changes
  "Build changes that detach the instance (and its descendants) from any
  component."
  [changes shape-id file-data page-id libraries]
  (cll/generate-detach-component changes shape-id file-data page-id libraries))

(defn delete-component-changes
  "Build changes that mark the local component as deleted."
  [changes library-data component-id page-id]
  (-> changes
      (cb/with-library-data library-data)
      (cb/delete-component component-id page-id)))

;; --- LIBRARY COLORS

(defn- validate-library-color!
  [color]
  (try
    (ctc/check-library-color color)
    (catch Exception e
      (raise-invalid-op! (str "Invalid library color: " (ex-message e))))))

(defn build-color
  "Validate and build a new library color from the add-library-color op."
  [id {:keys [name color opacity]}]
  (validate-library-color!
   (cond-> {:id id :name name :color color}
     (some? opacity) (assoc :opacity opacity))))

(defn update-color-map
  "Apply update-library-color attrs to the current library color."
  [current {:keys [attrs] :as op}]
  (when-not (map? attrs)
    (raise-invalid-op! "update-library-color requires an attrs map"))
  (let [attrs   (reduce-kv (fn [acc k v]
                             (assoc acc (if (string? k) (keyword k) k) v))
                           {}
                           attrs)
        unknown (remove #{:name :color :opacity} (keys attrs))]
    (when (seq unknown)
      (raise-invalid-op! (str "Unknown library color attrs: " (pr-str (vec unknown)))))
    (when (contains? attrs :name)
      (when-not (and (string? (:name attrs)) (seq (:name attrs)))
        (raise-invalid-op! (str "Invalid library color name: " (pr-str (:name attrs))))))
    (let [color (merge current (dissoc attrs :name))]
      (validate-library-color!
       (if (contains? attrs :name)
         (let [[path name] (cpn/split-group-name (:name attrs))]
           (assoc color :path path :name name))
         color)))))

(defn add-color-changes
  [changes library-data color]
  (-> changes
      (cb/with-library-data library-data)
      (cb/add-color color)))

(defn update-color-changes
  [changes library-data color]
  (-> changes
      (cb/with-library-data library-data)
      (cb/update-color color)))

(defn delete-color-changes
  [changes library-data color-id]
  (-> changes
      (cb/with-library-data library-data)
      (cb/delete-color color-id)))

;; --- LIBRARY TYPOGRAPHIES

(def ^:private typography-required-attrs
  #{:font-family :font-size :font-weight :line-height
    :letter-spacing :text-transform})

(def ^:private typography-attr-keys
  (conj typography-required-attrs :name
        :font-id :font-variant-id :font-style))

(defn- normalize-typography-attrs!
  [attrs require-all?]
  (when-not (map? attrs)
    (raise-invalid-op! "Library typography attrs must be a map"))
  (let [attrs   (reduce-kv (fn [acc k v]
                             (assoc acc (if (string? k) (keyword k) k) v))
                           {}
                           attrs)
        unknown (remove typography-attr-keys (keys attrs))]
    (when (seq unknown)
      (raise-invalid-op! (str "Unknown library typography attrs: " (pr-str (vec unknown)))))
    (when require-all?
      (let [missing (remove #(contains? attrs %) typography-required-attrs)]
        (when (seq missing)
          (raise-invalid-op!
           (str "Missing library typography attrs: " (pr-str (vec missing)))))))
    (reduce-kv
     (fn [acc k v]
       (if (= k :name)
         (do
           (when-not (and (string? v) (seq v))
             (raise-invalid-op! (str "Invalid library typography name: " (pr-str v))))
           (assoc acc k v))
         (cond
           (string? v) (assoc acc k v)
           (number? v) (assoc acc k (str v))
           :else (raise-invalid-op! (str "Invalid " (name k) ": " (pr-str v))))))
     {}
     attrs)))

(defn- validate-library-typography!
  [typography]
  (try
    (ctt/check-typography typography)
    (catch Exception e
      (raise-invalid-op! (str "Invalid library typography: " (ex-message e))))))

(defn build-typography
  "Validate and build a new library typography from the
  add-library-typography op."
  [id name attrs]
  (let [params     (normalize-typography-attrs! attrs true)
        typography (ctt/make-typography (merge params {:id id :name name}))]
    (validate-library-typography! typography)))

(defn update-typography-map
  "Apply update-library-typography attrs to the current typography."
  [current attrs]
  (let [params     (normalize-typography-attrs! attrs false)
        typography (merge current (dissoc params :name))]
    (validate-library-typography!
     (if (contains? params :name)
       (let [[path name] (cpn/split-group-name (:name params))]
         (assoc typography :path path :name name))
       typography))))

(defn add-typography-changes
  [changes library-data typography]
  (-> changes
      (cb/with-library-data library-data)
      (cb/add-typography typography)))

(defn update-typography-changes
  [changes library-data typography]
  (-> changes
      (cb/with-library-data library-data)
      (cb/update-typography typography)))

(defn delete-typography-changes
  [changes library-data typography-id]
  (-> changes
      (cb/with-library-data library-data)
      (cb/delete-typography typography-id)))
