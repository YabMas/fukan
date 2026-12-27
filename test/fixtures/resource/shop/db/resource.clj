(ns shop.db.resource
  (:require [fukan.resource :refer [Resource]]))

(def Conn "One connection, for one unit of work." [:map [:rows :any]])

(Resource PrimaryPool
  "The connections to the primary."
  {:schema [:map [:rows :any]]
   :start 'shop.db/start-pool
   :stop 'shop.db/close-pool})

(Resource Database
  "The way to the shop's data."
  {:schema [:map [:primary :any]]
   :start 'shop.db/database})
