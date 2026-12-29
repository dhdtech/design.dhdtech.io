;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns app.rpc.commands.mcp
  (:require
   [app.common.exceptions :as ex]
   [app.common.schema :as sm]
   [app.common.uuid :as uuid]
   [app.db :as db]
   [app.mcp.codegen :as codegen]
   [app.mcp.design :as design]
   [app.mcp.read :as read]
   [app.rpc :as-alias rpc]
   [app.rpc.doc :as-alias doc]
   [app.util.services :as sv]))

(def ^:private schema:params
  [:map {:title "mcp-apply-design-ops"}
   [:file-id ::sm/uuid]
   [:ops [:vector {:min 1} design/schema:op]]
   [:expected-revn {:optional true} [:int {:min 0}]]
   [:session-id {:optional true} ::sm/uuid]])

(def ^:private schema:result
  [:map {:title "mcp-apply-design-ops-result"}
   [:revn {:min 0} ::sm/int]
   [:results
    [:vector
     [:map
      [:index ::sm/int]
      [:op :string]
      [:ref {:optional true} :string]
      [:id {:optional true} ::sm/uuid]]]]])

(sv/defmethod ::mcp-apply-design-ops
  {::doc/added "2.20"
   ::sm/params schema:params
   ::sm/result schema:result
   ::db/transaction true}
  [cfg {:keys [::rpc/profile-id file-id ops expected-revn session-id]}]
  (design/apply-ops! cfg {:file-id file-id
                          :profile-id profile-id
                          :ops ops
                          :expected-revn expected-revn
                          :session-id session-id}))

(def ^:private schema:read-params
  [:map {:title "mcp-read"}
   [:file-id ::sm/uuid]
   [:page-id {:optional true} [:or ::sm/uuid :string]]
   [:node-id {:optional true} [:or ::sm/uuid :string]]
   [:depth {:optional true} [:int {:min 0}]]
   [:max-nodes {:optional true} [:int {:min 1}]]])

(def ^:private schema:token-defs-params
  [:map {:title "mcp-get-token-defs"}
   [:file-id ::sm/uuid]])

(sv/defmethod ::mcp-get-metadata
  {::doc/added "2.20"
   ::sm/params schema:read-params
   ::db/transaction true}
  [cfg {:keys [::rpc/profile-id file-id page-id node-id depth max-nodes]}]
  (read/metadata cfg {:file-id file-id
                      :profile-id profile-id
                      :page-id page-id
                      :node-id node-id
                      :depth depth
                      :max-nodes max-nodes}))

(sv/defmethod ::mcp-get-design-context
  {::doc/added "2.20"
   ::sm/params schema:read-params
   ::db/transaction true}
  [cfg {:keys [::rpc/profile-id file-id page-id node-id depth max-nodes]}]
  (read/design-context cfg {:file-id file-id
                            :profile-id profile-id
                            :page-id page-id
                            :node-id node-id
                            :depth depth
                            :max-nodes max-nodes}))

(sv/defmethod ::mcp-get-token-defs
  {::doc/added "2.20"
   ::sm/params schema:token-defs-params
   ::db/transaction true}
  [cfg {:keys [::rpc/profile-id file-id]}]
  (read/token-defs cfg {:file-id file-id
                        :profile-id profile-id}))

(def ^:private schema:generate-code-params
  [:map {:title "mcp-generate-code"}
   [:file-id ::sm/uuid]
   [:page-id {:optional true} ::sm/uuid]
   [:node-id {:optional true} ::sm/uuid]
   [:format [:enum "css" "html" "svg"]]
   [:include-children {:optional true} ::sm/boolean]])

(def ^:private schema:generate-code-result
  [:map {:title "mcp-generate-code-result"}
   [:format :string]
   [:code :string]
   [:revn ::sm/int]])

(sv/defmethod ::mcp-generate-code
  {::doc/added "2.20"
   ::sm/params schema:generate-code-params
   ::sm/result schema:generate-code-result
   ::db/transaction true}
  [cfg {:keys [::rpc/profile-id file-id page-id node-id format include-children]}]
  (let [file   (read/load-file! cfg file-id profile-id)
        anchor (read/locate-anchor file page-id node-id)]
    (when (nil? anchor)
      (ex/raise :type :validation
                :code :missing-anchor
                :hint "generate-code requires page-id or node-id"))
    (let [{:keys [objects root-id]} anchor
          roots  (if (= root-id uuid/zero)
                   (vec (:shapes (get objects root-id)))
                   [root-id])
          shapes (if (false? include-children)
                   (mapv #(dissoc (get objects %) :shapes) roots)
                   roots)
          code   (codegen/generate-code objects shapes format)]
      {:format format
       :code   code
       :revn   (:revn file)})))
