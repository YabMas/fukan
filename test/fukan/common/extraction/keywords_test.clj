(ns fukan.common.extraction.keywords-test
  "What the keywords the code writes are for: a key taken out of an argument, one handed to a
   function, one written beside a function in a map."
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.canvas.core.structure :as s]
            [fukan.common.extraction.core :as tc]
            [fukan.cozo.build :as build]
            [fukan.cozo.query :as cq]))

(def ^:private paths ["test/fixtures/keywords/parts.clj" "test/fixtures/keywords/table.clj"])

(def ^:private roots (delay (into {} (:roots (tc/extract-roots paths)))))

(def ^:private db (delay (build/model->cozo [] (tc/extract-roots paths))))

(defn- clauses [id rk] (filter (comp #{rk} :rk) (:clauses (@roots id))))

(defn- word [value] (first (vals (:scalars value))))

(defn- drawn [id] (into #{} (comp (mapcat :targets) (map word)) (clauses id :draws)))

(defn- passed [id] (into #{} (mapcat (fn [{:keys [targets labels]}] (map vector (map :id targets) labels))) (clauses id :passes)))

(defn- rows [id]
  (for [row (mapcat :targets (clauses id :rows))
        :let [{:keys [keyed beside]} (into {} (map (juxt :rk identity)) (:clauses row))]]
    [(:val/under (:scalars row)) (:id (first (:targets keyed))) (mapv vector (:labels beside) (map word (:targets beside)))]))

(deftest a-key-taken-out-of-an-argument
  (is (= #{"held"} (drawn "parts/renamed")) "destructured")
  (is (= #{"a" "b" "d" "e" "f" "g" "h"} (drawn "parts/looks"))
      "looked up in, or bound from, an argument, and not what is looked up in something else")
  (is (= #{"held" "mail" "parts/name" "user"} (drawn "parts/made"))
      "by the function a definition makes, at any depth of the pattern")
  (is (= #{"parts/own" "kind"} (drawn "parts/run[[:x :y]]@parts")) "a method's; `::keys` are its namespace's")
  (is (= #{"held"} (drawn "parts/part")) "as far as the keys are written down"))

(deftest a-keyword-handed-to-a-function
  (is (= #{["parts/part" "db"] ["parts/part" "mail"]} (passed "parts/view")) "threaded or not")
  (is (= #{["parts/part" "db"]} (passed "parts/made")))
  (is (= #{["parts/part" "db"]} (passed "parts/run[[:x :y]]@parts")))
  (is (empty? (passed "parts/renamed")) "a call that hands it a value says nothing of which"))

(deftest a-function-beside-keywords-in-a-map
  (is (= [["handler" "parts/view" [["needs" "db"] ["needs" "mail"]]]
          ["handler" "parts/made" [["parts/tag" "p/loud"]]]]
         (rows "table/routes"))
      "each row with its own, in the order written, and none for a map that says nothing")
  (is (= [["load" "parts/load!" [["needs" "db"] ["needs" "mail"]]]] (rows "table/page"))
      "a map keyed alike speaks of the function under the same key")
  (is (= [["start" "parts/looks" [["needs" "a"] ["needs" "b"]]]] (rows "table")) "a form that defines nothing")
  (is (empty? (rows "table/plain")) "a function of another library, and one further inside a value, are not held by the map"))

(deftest a-law-ties-what-a-row-says-to-what-its-function-does
  (let [ask (fn [query] (set (cq/q query @db (s/vocab-rules))))]
    (testing "declared by the row and handed to the function that takes it"
      (is (= #{["view" "db"] ["view" "mail"]}
             (ask '[:find ?n ?k :in $ %
                    :where (keyed ?row ?f) [?f :entity/name ?n]
                    [?b :rel/from ?row] [?b :rel/kind :beside] [?b :rel/label "needs"] [?b :rel/to ?w] [?w :val/value ?k]
                    [?p :rel/from ?f] [?p :rel/kind :passes] [?p :rel/label ?k]]))))
    (testing "in the order the function takes its parameters"
      (is (= #{["load!" "db" "mail"]}
             (ask '[:find ?n ?k ?l :in $ %
                    :where (keyed ?row ?f) [?f :entity/name ?n]
                    [?b :rel/from ?row] [?b :rel/label "needs"] [?b :rel/order ?i] [?b :rel/to ?w] [?w :val/value ?k]
                    [?c :rel/from ?row] [?c :rel/label "needs"] [?c :rel/order ?j] [?c :rel/to ?v] [?v :val/value ?l]
                    [(< ?i ?j)]
                    [?s :rel/from ?f] [?s :rel/kind :takes] [?s :rel/order ?x] [?s :rel/to ?p] [?p :val/value ?k]
                    [?t :rel/from ?f] [?t :rel/kind :takes] [?t :rel/order ?y] [?t :rel/to ?q] [?q :val/value ?l]
                    [(< ?x ?y)]]))))))

(deftest what-keywords-are-for-moves-no-digest
  ;; the source digests cover the text, so a verdict traced before the relations were extracted stays
  (let [facts   (tc/extract-roots paths)
        without (update facts :roots
                        (partial map (fn [[id iv]] [id (update iv :clauses (partial filterv #(not (#{:draws :passes :rows} (:rk %)))))])))
        digests (fn [f] (into {} (cq/q '[:find ?i ?d :where [?n :entity/id ?i] [?n :digest/self ?d]]
                                       (build/model->cozo [] f))))
        before  (digests without)]
    (is (= before (select-keys (digests facts) (keys before))))))
