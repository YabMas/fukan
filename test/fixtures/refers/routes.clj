(ns routes
  "Functions reached through what holds them: a table, and a form run when the namespace loads."
  (:require [pool]))

(defn ^:private put [] (pool/open))

(def handlers {:put put})

(def aliased pool/client)

(defn dispatch [k] ((handlers k)))

(defn via-alias [] aliased)

(defmulti render :kind)
(defmethod render :pool [_ {:keys [theme]} client] [theme client pool/client])

(defn plain [x] (inc x))

(alter-var-root #'pool/client (constantly (plain 1)))
