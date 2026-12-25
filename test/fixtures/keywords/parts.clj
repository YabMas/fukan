(ns parts
  "Functions that are handed a thing in a map, or by a keyword.")

(defn part [holder id] (get-in holder [:held id]))

(defn view [request] [(part request :db) (-> request (part :mail))])

(defn renamed [{:keys [held] :as request}] (part request held))

(def made (constantly (fn [{{:keys [mail]} :held :keys [parts/name] :as r}] [mail name (:user r) (part r :db)])))

(defn looks
  [request other]
  (let [{:keys [a]} request, b (:b request), local {:c 1}]
    [a b (get request :d) (get-in other [:e :f]) (-> request :g :h) (:c local) (:i b)]))

(defmulti run :kind)
(defmethod run [:x :y] [{::keys [own] :keys [kind]} conn] [own kind conn (part {} :db)])

(defn load! [db mail in] [db mail in])
