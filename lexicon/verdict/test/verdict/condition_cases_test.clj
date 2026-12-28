(ns verdict.condition-cases-test
  "Verdict held to what the condition language means (`lexicon.condition-cases`): every case answers
   the rows it says or is refused for the reason it says, and one that asks what verdict does not
   evaluate is refused for that."
  (:require
   [clojure.test :refer [deftest is testing]]
   [lexicon.condition :as condition]
   [lexicon.condition-cases :as cases]
   [verdict.query :as q]))

(defn- answer
  "The rows of `case`, an entity as `[kind id]`, or the reason it is refused, a gap as `[:gap f]`."
  [{:keys [find where rules entities given]}]
  (try
    (set (for [row (q/query (q/context cases/world (or rules []) {:refs cases/refs}) {:find find :where where} (or given {}))]
           (mapv (fn [v x] (if-let [k (get entities v)] [k x] x)) find row)))
    (catch clojure.lang.ExceptionInfo e
      (let [{:keys [refused feature]} (ex-data e)] (if feature [:gap feature] (or refused (throw e)))))))

(defn- gap-of
  "What the case asks that verdict does not evaluate."
  [{:keys [where rules find given]}]
  (let [read (condition/check-rules (or rules []) {:gaps q/gaps})]
    (some :feature (concat (:problems read) (:problems (condition/check where {:rules (:rules read) :given (keys given) :find find :gaps q/gaps}))))))

(deftest every-case
  (doseq [{:keys [says rows refused] :as c} cases/cases
          :let [gap (when-not refused (gap-of c))]]
    (testing (str (:case c) ": " says)
      (is (= (cond gap [:gap gap] refused refused :else rows) (answer c)))
      (is (= (answer c) (answer (update c :where (comp vec reverse)))) "whatever order its clauses are in"))))

(deftest every-gap-is-shown
  (is (= (set (keys q/gaps)) (set (keep gap-of (remove :refused cases/cases))))
      "each thing verdict does not evaluate has a case that asks for it"))
