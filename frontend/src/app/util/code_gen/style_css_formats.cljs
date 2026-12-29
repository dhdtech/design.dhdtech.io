;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns app.util.code-gen.style-css-formats
  (:require
   [app.common.code-gen.style-css-formats :as ccf]
   [app.config :as cfg]))

(def css-formatters ccf/css-formatters)

(defn format-color-value
  "Format a color value to a CSS compatible string based on the given format."
  [value options]
  (ccf/format-color-value value (assoc options :resolve-media cfg/resolve-file-media)))

(def format-shadow->css ccf/format-shadow->css)
(def format-string-or-size-array ccf/format-string-or-size-array)
(def format-blur ccf/format-blur)
(def format-value ccf/format-value)
