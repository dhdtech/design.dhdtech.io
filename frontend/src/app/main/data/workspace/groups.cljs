;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns app.main.data.workspace.groups
  (:require
   [app.common.data :as d]
   [app.common.data.macros :as dm]
   [app.common.files.changes-builder :as pcb]
   [app.common.files.helpers :as cfh]
   [app.common.logic.groups :as groups]
   [app.common.types.component :as ctk]
   [app.common.types.container :as ctn]
   [app.common.types.shape.layout :as ctl]
   [app.common.uuid :as uuid]
   [app.main.data.changes :as dch]
   [app.main.data.helpers :as dsh]
   [app.main.data.workspace.selection :as dws]
   [app.main.data.workspace.undo :as dwu]
   [beicon.v2.core :as rx]
   [potok.v2.core :as ptk]))

(def shapes-for-grouping groups/shapes-for-grouping)
(def prepare-create-group groups/prepare-create-group)
(def remove-group-changes groups/remove-group-changes)
(def remove-frame-changes groups/remove-frame-changes)


;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;
;; GROUPS
;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;

(defn group-shapes
  [id ids & {:keys [change-selection?] :or {change-selection? false}}]
  (ptk/reify ::group-shapes
    ptk/WatchEvent
    (watch [it state _]
      (let [id (d/nilv id (uuid/next))
            page-id  (:current-page-id state)
            objects  (dsh/lookup-page-objects state page-id)

            shapes
            (->> ids
                 (cfh/clean-loops objects)
                 (remove #(ctn/has-any-copy-parent? objects (get objects %)))
                 (shapes-for-grouping objects)
                 (remove ctk/is-variant?))

            parents  (into #{} (map :parent-id) shapes)]
        (when-not (empty? shapes)
          (let [[group changes]
                (prepare-create-group (pcb/empty-changes it) id objects page-id shapes "Group" false)]
            (rx/of (dch/commit-changes changes)
                   (when change-selection?
                     (dws/select-shapes (d/ordered-set (:id group))))
                   (ptk/data-event :layout/update {:ids parents}))))))))

(defn group-selected
  []
  (ptk/reify ::group-selected
    ptk/WatchEvent
    (watch [_ state _]
      (let [selected (dsh/lookup-selected state)]
        (rx/of (group-shapes nil selected :change-selection? true))))))

(defn ungroup-shapes
  [ids & {:keys [change-selection?] :or {change-selection? false}}]
  (ptk/reify ::ungroup-shapes
    ptk/WatchEvent
    (watch [it state _]
      (let [page-id (:current-page-id state)
            objects (dsh/lookup-page-objects state page-id)

            prepare
            (fn [shape-id]
              (let [shape (get objects shape-id)
                    changes
                    (cond
                      (or (cfh/group-shape? shape) (cfh/bool-shape? shape))
                      (remove-group-changes it page-id shape objects)

                      (cfh/frame-shape? shape)
                      (remove-frame-changes it page-id shape objects))]

                (cond-> changes
                  (ctl/grid-layout? objects (:parent-id shape))
                  (pcb/update-shapes [(:parent-id shape)] ctl/assign-cells {:with-objects? true}))))

            ids (->> ids
                     (remove #(ctn/has-any-copy-parent? objects (get objects %)))
                     ;; components can't be ungrouped
                     (remove #(ctk/instance-head? (get objects %)))
                     (remove #(ctk/is-variant-container? (get objects %))))

            changes-list (sequence (keep prepare) ids)

            parents (into #{}
                          (comp (map #(cfh/get-parent objects %))
                                (keep :id))
                          ids)

            child-ids
            (into (d/ordered-set)
                  (mapcat #(dm/get-in objects [% :shapes]))
                  ids)

            changes {:redo-changes (vec (mapcat :redo-changes changes-list))
                     :undo-changes (vec (mapcat :undo-changes changes-list))
                     :origin it}
            undo-id (js/Symbol)]

        (when-not (empty? ids)
          (rx/of (dwu/start-undo-transaction undo-id)
                 (dch/commit-changes changes)
                 (ptk/data-event :layout/update {:ids parents})
                 (dwu/commit-undo-transaction undo-id)
                 (when change-selection?
                   (dws/select-shapes child-ids))))))))

(defn ungroup-selected
  []
  (ptk/reify ::ungroup-selected
    ptk/WatchEvent
    (watch [_ state _]
      (let [selected (dsh/lookup-selected state)]
        (rx/of (ungroup-shapes selected :change-selection? true))))))

(defn mask-group
  ([]
   (mask-group nil))
  ([ids]
   (ptk/reify ::mask-group
     ptk/WatchEvent
     (watch [it state _]
       (let [page-id     (:current-page-id state)
             objects     (dsh/lookup-page-objects state page-id)
             selected    (->> (or ids (dsh/lookup-selected state))
                              (cfh/clean-loops objects)
                              (remove #(ctn/has-any-copy-parent? objects (get objects %))))
             shapes      (shapes-for-grouping objects selected)
             first-shape (first shapes)]
         (when-not (empty? shapes)
           (let [;; If the selected shape is a group, we can use it. If not,
                 ;; create a new group and set it as masked.
                 [group changes]
                 (if (and (= (count shapes) 1)
                          (= (:type (first shapes)) :group))
                   [first-shape (-> (pcb/empty-changes it page-id)
                                    (pcb/with-objects objects))]
                   (prepare-create-group (pcb/empty-changes it) (uuid/next) objects page-id shapes "Mask" true))

                 changes  (-> changes
                              (pcb/update-shapes (:shapes group)
                                                 (fn [shape]
                                                   (assoc shape
                                                          :constraints-h :scale
                                                          :constraints-v :scale)))
                              (pcb/update-shapes [(:id group)]
                                                 (fn [group]
                                                   (assoc group
                                                          :masked-group true
                                                          :selrect (:selrect first-shape)
                                                          :points (:points first-shape)
                                                          :transform (:transform first-shape)
                                                          :transform-inverse (:transform-inverse first-shape))))
                              (pcb/resize-parents [(:id group)]))
                 undo-id (js/Symbol)]

             (rx/of (dwu/start-undo-transaction undo-id)
                    (dch/commit-changes changes)
                    (dws/select-shapes (d/ordered-set (:id group)))
                    (ptk/data-event :layout/update {:ids [(:id group)]})
                    (dwu/commit-undo-transaction undo-id)))))))))

(defn unmask-group
  ([]
   (unmask-group nil))

  ([ids]
   (ptk/reify ::unmask-group
     ptk/WatchEvent
     (watch [it state _]
       (let [page-id  (:current-page-id state)
             objects  (dsh/lookup-page-objects state page-id)

             masked-groups (->> (d/nilv ids (dsh/lookup-selected state))
                                (map  #(get objects %))
                                (filter #(or (= :bool (:type %)) (= :group (:type %)))))

             changes (reduce (fn [changes mask]
                               (-> changes
                                   (pcb/update-shapes [(:id mask)]
                                                      (fn [shape]
                                                        (dissoc shape :masked-group)))
                                   (pcb/resize-parents [(:id mask)])))
                             (-> (pcb/empty-changes it page-id)
                                 (pcb/with-objects objects))
                             masked-groups)]

         (rx/of (dch/commit-changes changes)))))))
