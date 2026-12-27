(ns shop.system
  (:require [fukan.system :as system]
            [shop.db.resource :as db]
            [shop.mail.resource :as mail]))

(system/register db/Database)
(system/register mail/Mailer)
