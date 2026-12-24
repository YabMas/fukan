(ns fukan.common.extraction.reference-test
  "What the code names without calling it: the definitions that are no functions, who reads them,
   and what is reached through one."
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.canvas.core.structure :as s]
            [fukan.common.extraction.core :as tc]
            [fukan.cozo.build :as build]
            [fukan.cozo.query :as cq]))

(def ^:private paths ["test/fixtures/refers/pool.clj" "test/fixtures/refers/routes.clj"])

(def ^:private roots (delay (into {} (:roots (tc/extract-roots paths)))))

(def ^:private db (delay (build/model->cozo [] (tc/extract-roots paths))))

(defn- named [id rk]
  (into #{} (comp (filter (comp #{rk} :rk)) (mapcat :targets) (map :id)) (:clauses (@roots id))))

(deftest a-definition-that-is-no-function-is-a-node-of-its-own
  (is (= #{"pool/client" "pool/Client"} (named "pool" :defines))
      "a `declare` beside its definition is one var, so one node")
  (is (= #{"pool/open" "pool/send!" "pool/copy!"} (named "pool" :child)) "and none is a member a design could declare"))

(deftest a-function-names-the-values-and-schemas-it-uses
  (is (= #{"pool/client"} (named "pool/open" :refers)))
  (is (= #{"pool/Client"} (named "pool/send!" :refers)) "a signature written in a schema names it")
  (is (= #{"routes/handlers"} (named "routes/dispatch" :refers)))
  (is (= #{"pool/client"} (named "routes/render[:pool]@routes" :refers)) "a method's body, as a function's"))

(deftest a-call-stays-a-call-and-nothing-else
  (is (= #{"pool/open"} (named "routes/put" :calls)))
  (is (empty? (named "routes/put" :refers)))
  (is (empty? (named "routes/dispatch" :calls)) "what a table holds is reached, not called"))

(deftest what-names-something-outside-every-function-says-so
  (is (= #{"routes/put"} (named "routes/handlers" :refers)) "a value holds the functions its form names")
  (is (= #{"pool/client"} (named "routes/aliased" :refers)))
  (is (= #{"pool/client" "routes/plain"} (named "routes" :refers)) "a form run at load is the namespace's"))

(deftest reach-goes-through-a-table-and-an-alias
  (testing "the readers of a held value, however far"
    (is (= #{"open" "put" "handlers" "dispatch" "aliased" "via-alias" "render[:pool]" "routes"}
           (set (map #(re-find #"[^/\[]+(?:\[[^\]]*\])?(?=$|@)" %)
                     (cq/q '[:find [?n ...] :in $ % ?t :where [?t* :entity/id ?t] (reaches ?a ?t*) [?a :entity/name ?n]]
                           @db (s/vocab-rules) "pool/client")))))))

;; ── what a function is handed ───────────────────────────────────────────────

(defn- taken [id]
  (into #{} (comp (filter (comp #{:takes} :rk)) (mapcat :targets) (mapcat (comp vals :scalars))) (:clauses (@roots id))))

(deftest a-function-takes-what-its-parameters-are-called
  (is (= #{"c" "body"} (taken "pool/send!")) "beside an inline schema")
  (is (= #{"client" "from"} (taken "pool/copy!"))
      "over every arity, and neither a key of a map nor the rest of the arguments")
  (is (empty? (taken "pool/open")))
  (is (= #{"client"} (taken "routes/render[:pool]@routes")) "a method's, though clj-kondo lists no arity of one"))

(deftest one-name-is-one-node
  (is (= #{"copy!" "render[:pool]@routes"}
         (set (map #(re-find #"[^/]+$" %)
                   (cq/q '[:find [?n ...] :in $ % :where [?p :val/value "client"] (takes ?f ?p) [?f :entity/name ?n]]
                         @db (s/vocab-rules)))))))

(deftest what-is-named-moves-no-digest
  ;; a verdict traced before the relation was extracted stays current
  (let [facts    (tc/extract-roots paths)
        without  (update facts :roots
                         (fn [rs] (for [[id iv] rs :when (not= :fukan.common.extraction.clojure.operation/Def (:tag iv))]
                                    [id (update iv :clauses (partial filterv #(not (#{:refers :defines :takes} (:rk %)))))])))
        digests  (fn [f] (into {} (cq/q '[:find ?i ?d :where [?n :entity/id ?i] [?n :digest/self ?d]]
                                        (build/model->cozo [] f))))
        before   (digests without)]
    (is (= before (select-keys (digests facts) (keys before))))))
