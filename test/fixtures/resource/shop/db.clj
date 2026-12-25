(ns shop.db
  (:require [malli.experimental :as mx]
            [shop.resources :refer [Config Conn Database PrimaryPool]]))

(mx/defn start-pool :- PrimaryPool [config :- Config] {:rows (:rows config) :open? (atom true)})

(mx/defn close-pool [pool :- PrimaryPool] (reset! (:open? pool) false))

(mx/defn database :- Database [primary :- PrimaryPool] {:primary primary})

(mx/defn query [db :- Database f :- [:=> [:cat Conn] :any]] (f {:rows (:rows (:primary db))}))
