(ns shop.web
  (:require [fukan.system :as system]
            [shop.book :as book]
            [shop.system :as shop]))

(defn page [{:keys [running id]}]
  (book/view (system/part running shop/Database) id))
