(ns shop.resources
  (:require [fukan.resource :as r :refer [Resource]]))

(def Conn "One connection, for one unit of work." [:map [:rows :any]])

(Resource Config
  "What the system was given."
  {:schema :map})

(Resource PrimaryPool
  "The connections to the primary."
  {:schema [:map [:rows :any]]
   :start 'shop.db/start-pool
   :stop 'shop.db/close-pool})

(r/Resource Database
  "The way to the shop's data."
  {:schema [:map [:primary :any]]
   :start 'shop.db/database})

(Resource Mailer
  "Outbound mail, which a shop may run without."
  {:schema [:maybe [:map [:send! ifn?]]]
   :start 'shop.mail/start})
