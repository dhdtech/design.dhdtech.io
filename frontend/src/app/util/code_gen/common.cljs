;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns app.util.code-gen.common
  (:require
   [app.common.code-gen.common :as cgc]))

(def shape->selector cgc/shape->selector)
(def svg-markup? cgc/svg-markup?)
(def has-wrapper? cgc/has-wrapper?)
