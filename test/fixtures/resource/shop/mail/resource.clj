(ns shop.mail.resource
  (:require [fukan.resource :refer [Resource]]))

(Resource Mailer
  "Outbound mail, which a shop may run without."
  {:schema [:maybe [:map [:send! ifn?]]]
   :start 'shop.mail/start})
