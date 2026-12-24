(ns pool
  "State a var holds, read by name, and the schema a function's signature is written in."
  (:require [malli.experimental :as mx]))

(declare client)
(defonce client nil)

(def Client [:map [:url :string]])

(defn open [] client)

(mx/defn send! :- :any
  [c :- Client body :- :string]
  (str (:url c) body))

(defn copy!
  ([client from] (copy! client from from))
  ([^String client from {:keys [bucket]} & more] [client from bucket more]))
