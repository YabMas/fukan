(ns shop.book
  (:require [fukan.system :as system]
            [malli.experimental :as mx]
            [shop.db :as db]
            [shop.db.resource :refer [Conn Database]]
            [shop.mail :as mail]
            [shop.system :as shop]))

(mx/defn row [conn :- Conn id :- :int] (get (:rows conn) id))

(mx/defn view [database :- Database id :- :int] (db/query database #(row % id)))

;; Four mistakes: a step called without a connection, an operation without the database, a mailer of its
;; own, and a system taken apart here.
(defn stray [] (row nil 5))
(defn unhanded [] (view nil 5))
(defn own-mailer [] (mail/start {}))
(defn picks-its-own [running] (system/part running shop/Mailer))
