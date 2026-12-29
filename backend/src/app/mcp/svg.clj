;; This Source Code Form is subject to the terms of the Mozilla Public
;; License, v. 2.0. If a copy of the MPL was not distributed with this
;; file, You can obtain one at http://mozilla.org/MPL/2.0/.
;;
;; Copyright (c) KALEIDOS SUBSIDIARY SL

(ns app.mcp.svg
  (:require
   [app.common.exceptions :as ex]
   [clojure.string :as str]
   [clojure.xml :as xml])
  (:import
   clojure.lang.XMLHandler
   java.io.ByteArrayInputStream
   java.io.InputStream
   javax.xml.parsers.SAXParserFactory
   javax.xml.XMLConstants))

(defn- malformed!
  [cause]
  (ex/raise :type :validation
            :code :invalid-op
            :hint (str "Malformed SVG: " (ex-message cause))))

(defn- secure-start-parse
  [^InputStream input ^XMLHandler handler]
  (.. (doto (SAXParserFactory/newInstance)
        (.setFeature XMLConstants/FEATURE_SECURE_PROCESSING true)
        (.setFeature "http://apache.org/xml/features/disallow-doctype-decl" true)
        (.setFeature "http://xml.org/sax/features/external-general-entities" false)
        (.setFeature "http://xml.org/sax/features/external-parameter-entities" false))
      (newSAXParser)
      (parse input handler)))

(defn- xmlns-decl?
  [k]
  (let [n (if (keyword? k) (name k) (str k))]
    (or (= n "xmlns")
        (str/starts-with? n "xmlns:"))))

(defn- element->map
  [element]
  (if (map? element)
    (let [tag   (:tag element)
          attrs (into {}
                      (keep (fn [[k v]]
                              (when-not (xmlns-decl? k)
                                [(keyword (if (keyword? k) (name k) (str k)))
                                 (str v)])))
                      (:attrs element))]
      {:tag (keyword (if (keyword? tag) (name tag) (str tag)))
       :attrs attrs
       :content (into []
                      (keep (fn [child]
                              (cond
                                (map? child)    (element->map child)
                                (string? child) (when-not (str/blank? child)
                                                  child)
                                :else           nil)))
                      (:content element))})
    element))

(defn parse-svg
  "Parses an SVG string into the map shape expected by
  app.common.files.shapes-builder/create-svg-shapes, matching the data shape
  produced by tubax/xml->clj on the frontend. Uses a secure SAX parser that
  rejects DOCTYPE declarations and preserves qualified attribute names."
  [name svg-string]
  (try
    (let [data (with-open [istream (ByteArrayInputStream. (.getBytes ^String svg-string "UTF-8"))]
                 (element->map (xml/parse istream secure-start-parse)))]
      (when-not (= :svg (:tag data))
        (ex/raise :type :validation
                  :code :invalid-op
                  :hint "SVG input must have an <svg> root element"))
      (assoc data :name name))
    (catch clojure.lang.ExceptionInfo e
      (if (= :validation (:type (ex-data e)))
        (throw e)
        (malformed! e)))
    (catch Exception e
      (malformed! e))))
