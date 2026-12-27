(ns shop.db
  (:require [malli.experimental :as mx]
            [shop.db.resource :refer [Conn Database PrimaryPool]]))

(mx/defn start-pool :- PrimaryPool [settings :- [:map [:rows :map]]] {:rows (:rows settings) :open? (atom true)})

(mx/defn close-pool [pool :- PrimaryPool] (reset! (:open? pool) false))

(mx/defn database :- Database [primary :- PrimaryPool] {:primary primary})

(mx/defn query [db :- Database f :- [:=> [:cat Conn] :any]] (f {:rows (:rows (:primary db))}))
