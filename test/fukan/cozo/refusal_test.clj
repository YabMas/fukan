(ns fukan.cozo.refusal-test
  "What a query is refused with: a sentence its author can act on, in plain text, naming the clause as
   it was written, whatever an input, a path or a slot's stored name made of it."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [fukan.canvas.core.structure :as s :refer [defstructure]]
            [fukan.cozo.build :as build]
            [fukan.cozo.query :as cq]
            ;; side-effect: registers the malli dialect + Clojure extractor + check engine
            [fukan.infra.model]))

(defstructure RfThing "A thing." {:rf-holds [:* RfThing]})
(defstructure RfOther "Another." {})

(RfThing rf-a)
(RfThing rf-b {:rf-holds [rf-a]})
(RfOther rf-c)

(s/defrelation :rf-wrap "test relation: a vocabulary rule whose body calls a rule that does not exist"
  [?a ?b] [(RfAbsent ?a ?b)])

(defn- db [] (build/with-grammar (build/vars->cozo [#'rf-a #'rf-b #'rf-c]) nil))

(def ^:private rf-b-ref [:entity/id "fukan.cozo.refusal-test/rf-b"])

(defn- refused
  "What `query` is refused with, run with `inputs` after the db and the vocab rules plus `extra`, as
   `[reason sentence]`; nil when it ran."
  [query extra & inputs]
  (try (apply cq/q query (db) (into (vec (s/vocab-rules)) extra) inputs) nil
       (catch clojure.lang.ExceptionInfo e
         (is (not (re-find #"\u001b|:=|\*t_|\br_[A-Za-z]|rf_" (ex-message e))) "plain text, nothing of the script")
         [(:refused (ex-data e)) (ex-message e)])))

(defmacro ^:private refuses
  "`query` is refused for `why`, naming each of `clauses`."
  [why clauses query & more]
  `(let [[why# says#] (refused ~query ~@(or (seq more) [[]]))]
     (is (= ~why why#) says#)
     (doseq [c# ~clauses] (is (str/includes? (str says#) (pr-str c#)) says#))))

(deftest a-call-to-a-missing-rule-names-its-clause
  (refuses :no-such-rule '[(RfNowhere ?n)] '[:find [?n ...] :in $ % :where (RfThing ?n) (RfNowhere ?n)])
  (testing "inside a rule handed in"
    (refuses :no-such-rule '[(RfNowhere ?n)] '[:find [?n ...] :in $ % :where (wrap ?n)] '[[(wrap ?n) (RfNowhere ?n)]]))
  (testing "inside a vocabulary rule, which is refused where it is reached and nowhere else"
    (refuses :no-such-rule '[(RfAbsent ?a ?b)] '[:find ?a ?b :in $ % :where (rf-wrap ?a ?b)])
    (is (= 2 (count (cq/q '[:find [?n ...] :in $ % :where (RfThing ?n)] (db) (s/vocab-rules)))))))

(deftest an-unbound-variable-is-named
  (testing "in the find" (refuses :unbound '[] '[:find [?n ...] :in $ % :where (RfThing ?m)]))
  (testing "in a test" (refuses :unbound '[[(= ?x "a")]] '[:find [?n ...] :in $ % :where (RfThing ?n) [(= ?x "a")]]))
  (testing "what only a negation names is not found"
    (refuses :unbound '[] '[:find [?n ...] :in $ % :where (not (RfThing ?n))])))

(deftest a-negation-of-the-whole-world-is-refused
  (doseq [n '[(not (RfOther ?m)) (not (RfOther _)) (not (or-join [?m] (RfThing ?m) (RfOther ?m))) (not [?z :entity/name ?w])]]
    (refuses :unsupported [n] (conj '[:find [?n ...] :in $ % :where (RfThing ?n) (not (RfOther ?n))] n)))
  (testing "in the body it stands in"
    (refuses :unsupported '[(not (RfThing ?m))]
             '[:find [?n ...] :in $ % :where (RfThing ?n) (or-join [?n] (and (RfThing ?n) (not (RfThing ?m))) (rf-holds ?n _))])
    (refuses :unsupported '[(not (rf-holds ?m _))]
             '[:find [?n ...] :in $ % :where (RfThing ?n) (RfThing ?m) (or-join [?n] (and (RfThing ?n) (not (rf-holds ?m _))))])
    (refuses :unsupported '[(not (RfOther ?m))] '[:find [?n ...] :in $ % :where (RfThing ?n) (neg ?n)]
             '[[(neg ?n) (RfThing ?n) (not (RfOther ?m))]]))
  (testing "one about something given is not"
    (is (= 2 (count (cq/q '[:find [?n ...] :in $ % ?x :where (RfThing ?n) (not (rf-holds ?n ?x)) (not (RfOther ?x))]
                          (db) (s/vocab-rules) [:entity/id "no such node"]))))
    (is (= [] (cq/q '[:find [?n ...] :in $ % ?x :where (RfThing ?n) (not-join [?x] (rf-holds ?x ?y) (RfThing ?y))]
                    (db) (s/vocab-rules) rf-b-ref))
        "a helper joined on an input alone")))

(deftest a-clause-is-shown-as-it-was-written
  (testing "with the variable an input took the place of"
    (refuses :no-such-rule '[(RfNowhere ?n ?nm)] '[:find [?n ...] :in $ % ?nm :where (RfThing ?n) (RfNowhere ?n ?nm)] [] "rf-a"))
  (testing "a path, not what it expands to"
    (doseq [path '[(path ?n :rf-nowhere ?m) (path ?n rf-nowhere ?m) (path ?n [:+ :rf-nowhere] ?m) (path ?n [:cat :rf-holds :rf-nowhere] ?m)]]
      (refuses :no-such-rule [path] (conj '[:find [?n ...] :in $ % :where (RfThing ?n)] path)))
    (refuses :no-such-rule '[(path ?n ?rel ?m)] '[:find ?n ?m :in $ % ?rel :where (path ?n ?rel ?m)] [] :rf-nowhere)))

(deftest a-literal-is-not-read-as-a-clause
  (refuses :no-such-rule '[(RfNowhere ?n)] '[:find [?n ...] :in $ % ?v :where [?n :entity/name ?v] (RfNowhere ?n)] []
           '(not-join [1] (RfThing ?n)))
  (refuses :no-such-rule '[(RfNowhere ?n [1 2])] '[:find [?n ...] :in $ % :where (RfThing ?n) (RfNowhere ?n [1 2])])
  (refuses :unsupported '[(not (RfOther ?z))] '[:find [?n ...] :in $ % :where (RfThing ?n) [?n :entity/name [?z]] (not (RfOther ?z))]))

(deftest a-value-an-expression-does-not-take-is-refused
  (refuses :unlike '[] '[:find [?n ...] :in $ % :where [?n :entity/name ?s] [(< ?s 3)]]))

(deftest a-rule-may-need-its-caller
  ;; One that is ONLY a negation finds nothing itself. It is a condition like any other, asked of what
  ;; its caller binds, under a negation too.
  (let [ask (fn [where]
              (set (cq/q (into '[:find [?nm ...] :in $ % :where [?n :entity/name ?nm]] where) (db)
                         (conj (vec (s/vocab-rules)) '[(rf-unheld ?x) (not (rf-holds ?x _))]))))]
    (is (= #{"rf-a"} (ask '[(RfThing ?n) (rf-unheld ?n)])))
    (is (= #{"rf-b"} (ask '[(RfThing ?n) (not (rf-unheld ?n))])))
    (refuses :unbound '[] '[:find [?x ...] :in $ % :where (rf-unheld ?x)] '[[(rf-unheld ?x) (not (rf-holds ?x _))]])))
