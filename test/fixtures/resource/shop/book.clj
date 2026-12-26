(ns shop.book
  (:require [malli.experimental :as mx]
            [shop.db :as db]
            [shop.mail :as mail]
            [shop.resources :refer [Conn Database]]))

(mx/defn row [conn :- Conn id :- :int] (get (:rows conn) id))

(mx/defn view [database :- Database id :- :int] (db/query database #(row % id)))

;; Three mistakes: a step called without a connection, an operation without the database, and a mailer of
;; its own.
(defn stray [] (row nil 5))
(defn unhanded [] (view nil 5))
(defn own-mailer [] (mail/start {}))
