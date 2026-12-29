;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns app.util.code-gen.style-css-values
  (:require
   [app.common.code-gen.style-css-values :as ccv]))

(def fill->color ccv/fill->color)
(def get-shape-position ccv/get-shape-position)
(def get-shape-size ccv/get-shape-size)
(def get-stroke-data ccv/get-stroke-data)
(def area-cell? ccv/area-cell?)
(def get-grid-coord ccv/get-grid-coord)
(def stroke-per-side-widths ccv/stroke-per-side-widths)
(def get-value ccv/get-value)
