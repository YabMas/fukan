(ns hooks.fukan.system
  "clj-kondo hooks for the library `fukan.system`."
  (:require [clj-kondo.hooks-api :as api]))

(defn register
  "`(register db/Database)` → `(def Database db/Database)`, which is what it defines."
  [{:keys [node]}]
  (let [resource (second (:children node))]
    {:node (api/list-node [(api/token-node 'def)
                           (with-meta (api/token-node (symbol (name (api/sexpr resource)))) (meta resource))
                           resource])}))
