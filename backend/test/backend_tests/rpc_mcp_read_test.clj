;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns backend-tests.rpc-mcp-read-test
  (:require
   [app.common.uuid :as uuid]
   [app.rpc :as-alias rpc]
   [backend-tests.helpers :as th]
   [clojure.string :as str]
   [clojure.test :as t]))

(t/use-fixtures :once th/state-init)
(t/use-fixtures :each th/database-reset)

(defn- create-file!
  [prof]
  (let [out (th/command! {::th/type :create-file
                          ::rpc/profile-id (:id prof)
                          :project-id (:default-project-id prof)
                          :name "test-file"})]
    (t/is (nil? (:error out)))
    (:result out)))

(defn- get-file!
  [prof file-id]
  (let [out (th/command! {::th/type :get-file
                          ::rpc/profile-id (:id prof)
                          :id file-id
                          :components-v2 true})]
    (t/is (nil? (:error out)))
    (:result out)))

(defn- run-cmd!
  [prof type params]
  (th/command! (merge {::th/type type
                       ::rpc/profile-id (:id prof)}
                      params)))

(defn- apply-ops!
  [prof file-id ops]
  (run-cmd! prof :mcp-apply-design-ops {:file-id file-id
                                        :ops ops}))

(defn- id-by-ref
  [out ref]
  (some #(when (= ref (:ref %)) (:id %))
        (get-in out [:result :results])))

(defn- seed-design!
  [prof]
  (let [file    (create-file! prof)
        file-id (:id file)
        page-id (first (get-in (get-file! prof file-id) [:data :pages]))
        out     (apply-ops!
                 prof file-id
                 [{:op :add-board
                   :page-id page-id
                   :ref "board"
                   :name "Board"
                   :x 0
                   :y 0
                   :width 200
                   :height 100}
                  {:op :add-text
                   :page-id page-id
                   :ref "text"
                   :parent-id "board"
                   :name "Hello"
                   :x 10
                   :y 10
                   :width 80
                   :height 20
                   :text "Hello"
                   :font-size 18
                   :font-family "sans-serif"
                   :font-weight 600
                   :grow-type "fixed"
                   :fills [{:fill-color "#ff0000" :fill-opacity 1}]}
                  {:op :add-rectangle
                   :page-id page-id
                   :ref "rect"
                   :parent-id "board"
                   :name "Rect"
                   :x 10
                   :y 40
                   :width 50
                   :height 30
                   :fills [{:fill-color "#00ff00" :fill-opacity 1}]}
                  {:op :update-shape
                   :page-id page-id
                   :shape-id "text"
                   :attrs {:opacity 0.5}}])]
    (t/is (nil? (:error out)))
    {:file-id  file-id
     :page-id  page-id
     :revn     (get-in out [:result :revn])
     :board-id (id-by-ref out "board")
     :text-id  (id-by-ref out "text")
     :rect-id  (id-by-ref out "rect")}))

(defn- find-node
  [node id]
  (cond
    (= id (:id node)) node
    (seq (:children node)) (some #(find-node % id) (:children node))))

(t/deftest metadata-returns-page-outline-and-revn
  (let [prof                  (th/create-profile* 1 {:is-active true})
        {:keys [file-id page-id revn board-id text-id]} (seed-design! prof)
        file-only             (:result (run-cmd! prof :mcp-get-metadata {:file-id file-id}))
        page-out              (:result (run-cmd! prof :mcp-get-metadata
                                                 {:file-id file-id
                                                  :page-id page-id}))
        board                 (find-node (:tree page-out) (str board-id))
        text                  (find-node (:tree page-out) (str text-id))]

    (t/is (= revn (:revn file-only)))
    (t/is (= "test-file" (:file-name file-only)))
    (t/is (= [{:id (str page-id) :name "Page 1"}] (:pages file-only)))
    (t/is (nil? (:tree file-only)))
    (t/is (false? (:truncated file-only)))
    (t/is (= [] (:omitted-ids file-only)))

    (t/is (= revn (:revn page-out)))
    (t/is (= (str uuid/zero) (get-in page-out [:tree :id])))
    (t/is (some? board))
    (t/is (= "Board" (:name board)))
    (t/is (some? text))
    (t/is (= "Hello" (:name text)))))

(t/deftest metadata-respects-depth
  (let [prof                       (th/create-profile* 1 {:is-active true})
        {:keys [file-id page-id board-id text-id]} (seed-design! prof)
        out                        (:result (run-cmd! prof :mcp-get-metadata
                                                      {:file-id file-id
                                                       :page-id page-id
                                                       :depth 1}))
        board                      (find-node (:tree out) (str board-id))]

    (t/is (true? (:truncated out)))
    (t/is (some #{(str text-id)} (:omitted-ids out)))
    (t/is (some? board))
    (t/is (empty? (:children board)))))

(t/deftest metadata-respects-max-nodes
  (let [prof                  (th/create-profile* 1 {:is-active true})
        {:keys [file-id page-id]} (seed-design! prof)
        out                   (:result (run-cmd! prof :mcp-get-metadata
                                                 {:file-id file-id
                                                  :page-id page-id
                                                  :max-nodes 1}))]

    (t/is (true? (:truncated out)))
    (t/is (empty? (get-in out [:tree :children])))))

(t/deftest design-context-includes-styles-and-text
  (let [prof                  (th/create-profile* 1 {:is-active true})
        {:keys [file-id text-id]} (seed-design! prof)
        out                   (:result (run-cmd! prof :mcp-get-design-context
                                                 {:file-id file-id
                                                  :node-id text-id}))
        node                  (:node out)
        fills                 (:fills node)
        text                  (:text node)]

    (t/is (= (str text-id) (:id node)))
    (t/is (= :text (:type node)))
    (t/is (= 0.5 (:opacity node)))
    (t/is (seq fills))
    (t/is (= "#ff0000" (:fill-color (first fills))))
    (t/is (= "Hello" (:characters text)))
    (t/is (= "18" (:font-size text)))
    (t/is (= "sans-serif" (:font-family text)))
    (t/is (= :fixed (:grow-type text)))
    (t/is (false? (:truncated out)))))

(t/deftest design-context-requires-anchor
  (let [prof               (th/create-profile* 1 {:is-active true})
        file               (create-file! prof)
        out                (run-cmd! prof :mcp-get-design-context
                                     {:file-id (:id file)})
        error              (:error out)]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))))

(t/deftest read-denied-for-unrelated-profile
  (let [owner              (th/create-profile* 1 {:is-active true})
        other              (th/create-profile* 2 {:is-active true})
        {:keys [file-id]}  (seed-design! owner)
        out                (run-cmd! other :mcp-get-metadata {:file-id file-id})
        error              (:error out)]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :not-found))))

(t/deftest generate-code-css-for-page
  (let [prof                  (th/create-profile* 1 {:is-active true})
        {:keys [file-id page-id board-id rect-id]} (seed-design! prof)
        revn                  (:revn (get-file! prof file-id))
        page-out              (:result (run-cmd! prof :mcp-generate-code
                                                 {:file-id file-id
                                                  :page-id page-id
                                                  :format "css"}))
        board-out             (:result (run-cmd! prof :mcp-generate-code
                                                 {:file-id file-id
                                                  :page-id page-id
                                                  :node-id board-id
                                                  :format "css"
                                                  :include-children false}))
        rect-out              (:result (run-cmd! prof :mcp-generate-code
                                                 {:file-id file-id
                                                  :page-id page-id
                                                  :node-id rect-id
                                                  :format "css"}))
        code                  (:code page-out)
        board-code            (:code board-out)
        rect-code             (:code rect-out)]

    (t/is (= "css" (:format page-out)))
    (t/is (= revn (:revn page-out)))
    (t/is (= revn (:revn board-out)))
    (t/is (= revn (:revn rect-out)))
    (t/is (str/includes? code "board-"))
    (t/is (str/includes? code "width: 200px"))
    (t/is (str/includes? code "font-size: 18px"))
    (t/is (str/includes? board-code "board-"))
    (t/is (str/includes? board-code "width: 200px"))
    (t/is (not (str/includes? board-code "font-size: 18px")))
    (t/is (str/includes? rect-code "rect-"))
    (t/is (str/includes? rect-code "width: 50px"))
    (t/is (not (str/includes? rect-code "board-")))
    (t/is (not (str/includes? rect-code "font-size: 18px")))))

(t/deftest generate-code-requires-anchor
  (let [prof  (th/create-profile* 1 {:is-active true})
        file  (create-file! prof)
        out   (run-cmd! prof :mcp-generate-code
                        {:file-id (:id file)
                         :format "css"})
        error (:error out)]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))))

(t/deftest generate-code-unknown-format-is-error
  (let [prof               (th/create-profile* 1 {:is-active true})
        {:keys [file-id page-id]} (seed-design! prof)
        out                (run-cmd! prof :mcp-generate-code
                                     {:file-id file-id
                                      :page-id page-id
                                      :format "yaml"})
        error              (:error out)]

    (t/is (some? error))
    (t/is (th/ex-of-type? error :validation))))

(t/deftest token-defs-returns-empty-collections-for-new-file
  (let [prof    (th/create-profile* 1 {:is-active true})
        file    (create-file! prof)
        file-id (:id file)
        revn    (:revn (get-file! prof file-id))
        out     (:result (run-cmd! prof :mcp-get-token-defs {:file-id file-id}))]

    (t/is (= revn (:revn out)))
    (t/is (= [] (:sets out)))
    (t/is (= [] (:themes out)))
    (t/is (= [] (:tokens out)))))
