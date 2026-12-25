(ns table
  "Functions held in maps, and what the maps say of them."
  (:require [parts :as p]))

(def routes
  ["/x" ["/view" {:get {:handler #'p/view :needs [:db :mail]} :post {:handler p/renamed}}]
   ["/made" {:get {:handler #'p/made, ::p/tag :p/loud}}]])

(defn page [] (vector {:load p/load! :render p/view :needs {:load [:db :mail] :other [:zoo]}}))

(doto {:start p/looks :needs #{:b :a}} prn)

(def plain {:handler inc :needs [:db] :schema [:map [:x p/view]]})
