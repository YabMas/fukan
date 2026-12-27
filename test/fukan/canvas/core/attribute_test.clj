(ns fukan.canvas.core.attribute-test
  "Attribute scope: a slot is written short and means the attribute of the structure that declares it."
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.canvas.core.assemble :as assemble]
            [fukan.canvas.core.attribute :as attribute]
            [fukan.canvas.core.structure :as s :refer [defrelation defstructure]]
            [fukan.common.typing.malli]
            [fukan.common.vocab.code.operation]
            [fukan.cozo.build :as build]
            [fukan.cozo.db :as db]
            [fukan.cozo.law :as law]
            [fukan.cozo.mirror :as mirror]
            [fukan.cozo.query :as cq]))

;; two unrelated structures with a slot of one name, meaning two things — and of two types
(defstructure Bolt "Fixture: `:grade` is a strength." {:grade :int}
  (law "a bolt is at least grade 8"
    {:key :attribute-test/weak-bolt :offenders [?b] :where [[?b :val/grade ?g] [(< ?g 8)]]}))
(defstructure Pupil "Fixture: `:grade` is a mark." {:grade :string})

(defstructure Vehicle "Fixture genus." {:wheels :int})
(defstructure Truck "Fixture species: inherits `:wheels`." {:load [:? :int]} (sub Vehicle))

(defrelation :attribute-test-marked "A pupil marked ?g." [?p ?g] [(is ?p Pupil) [?p :val/grade ?g]])

(Bolt weak {:grade 4})
(Bolt strong {:grade 10})
(Pupil ann {:grade "a"})
(Truck lorry {:wheels 6 :load 9})

(defn- model [] (build/vars->cozo [#'weak #'strong #'ann #'lorry]))

(defn- names [d q & in] (set (map first (apply cq/q q d in))))

(defn- refusal
  "The message `form` is refused with when it is declared, or nil."
  [form]
  (try (binding [*ns* (the-ns 'fukan.canvas.core.attribute-test)] (macroexpand form)) nil
       (catch Throwable e (ex-message (last (take-while some? (iterate ex-cause e)))))))

(deftest a-slot-is-stored-under-the-structure-that-declares-it
  (let [d    (model)
        held (into #{} (mapcat #(map first (db/q d (str "?[a] := *" % "[_, a, _]")))) ["t_int" "t_str"])]
    (is (contains? held "fukan.canvas.core.attribute-test.Bolt/grade"))
    (is (contains? held "fukan.canvas.core.attribute-test.Pupil/grade"))
    (is (contains? held "fukan.canvas.core.attribute-test.Vehicle/wheels") "an inherited slot under its genus")
    (is (contains? held "fukan.canvas.core.attribute-test.Truck/load"))
    (is (not-any? #(re-find #"^val/" %) held) "nothing is stored under a short name")))

(deftest one-name-means-each-structures-own-slot
  (let [d (model)]
    (is (= #{4 10} (names d '[:find ?g :where (is ?x ::Bolt) [?x :val/grade ?g]])))
    (is (= #{"a"} (names d '[:find ?g :where [?x :structure/of ::Pupil] [?x :val/grade ?g]])))
    (is (= #{"a"} (names d '[:find ?g :in $ % :where (attribute-test-marked ?p ?g)] (s/vocab-rules))))
    (is (= #{4 10} (names d '[:find ?g :where [?x :fukan.canvas.core.attribute-test.Bolt/grade ?g]]))
        "the attribute may be written in full, and then says itself whose it is")
    (is (= ["weak"] (map #(:entity/name (cq/entity d (ffirst (:offenders %))))
                         (filter #(= :attribute-test/weak-bolt (:key %)) (law/check d))))
        "a structure's own law reads its own slot without saying so")))

(deftest a-genus-slot-is-one-attribute-for-every-species
  (let [d (model)]
    (is (= #{6} (names d '[:find ?w :where (is ?x ::Truck) [?x :val/wheels ?w]])))
    (is (= #{6} (names d '[:find ?w :where (is ?x ::Vehicle) [?x :val/wheels ?w]])))
    (is (= #{6} (names d '[:find ?w :where (is ?x ::Vehicle) (is ?x ::Truck) [?x :val/wheels ?w]]))
        "said to be both, it still names one attribute")
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"declares no such slot"
                          (cq/q '[:find ?l :where (is ?x ::Vehicle) [?x :val/load ?l]] d))
        "a genus has no slot a species adds")))

(deftest a-reader-of-an-entity-meets-the-short-names
  (let [d (model)
        e (ffirst (cq/q '[:find ?x :where (is ?x ::Truck)] d))]
    (is (= {:val/wheels 6 :val/load 9} (select-keys (cq/entity d e) [:val/wheels :val/load])))
    (is (= (cq/entity d e) (get (cq/entities d [e]) e)))
    (is (= (:digest/self (cq/entity d e)) (assemble/node-digest (dissoc (cq/entity d e) :db/id) []))
        "so a digest recomputed from what is stored is the one the build took")))

(deftest an-unstated-read-is-refused-where-it-is-declared
  (testing "a relation, a law about another thing, and a query — each names the way out"
    (is (re-find #"\(is \?p Sort\)"
                 (refusal '(fukan.canvas.core.structure/defrelation :bad "d" [?p] [[?p :val/grade 3]]))))
    (is (re-find #"nothing in the same body says what \?b is"
                 (refusal '(fukan.canvas.core.structure/defstructure Bad "d" {:n :int}
                             (law "l" {:key :attribute-test/bad :offenders [?x] :where [[?b :val/grade 3]]})))))
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"does not say whose :grade"
                          (cq/q '[:find ?x :where [?x :val/grade 4]] (model)))))
  (testing "a slot only one structure declares is refused as well: the registry's present contents decide nothing"
    (is (refusal '(fukan.canvas.core.structure/defrelation :bad "d" [?p] [[?p :val/load 3]]))))
  (testing "said to be two things that each declare the name"
    (is (re-find #"declare it apart"
                 (refusal '(fukan.canvas.core.structure/defrelation :bad "d" [?p]
                             [(is ?p Bolt) (is ?p Pupil) [?p :val/grade ?g]]))))))

(defn- bad-law [scope where & [rules]]
  (list 'fukan.canvas.core.structure/defstructure 'Bad "d" {:grade :int}
        (list 'law "l" (cond-> {:key :attribute-test/bad :offenders '[?x] :where where}
                         scope (assoc :scope scope)
                         rules (assoc :rules rules)))))

(deftest only-a-declarations-own-subject-may-go-unsaid
  (testing "a law's first offender, where the law is about a structure's instances"
    (is (nil? (refusal (bad-law nil '[[?x :val/grade 3]]))))
    (is (nil? (refusal (bad-law ::Pupil '[[?x :val/grade "a"]]))))
    (is (re-find #"what \?x is" (refusal (bad-law :global '[[?x :val/grade 3]])))))
  (testing "another sort's slot of a name the law's own structure declares too is not taken for its own"
    (is (re-find #"nothing in the same body says what \?p is"
                 (refusal (bad-law nil '[[?x :val/grade ?g] [?p :val/grade ?g]]))))
    (is (nil? (refusal (bad-law nil '[[?x :val/grade ?g] (is ?p Pupil) [?p :val/grade ?g]])))))
  (testing "a rule's body says it itself, the subject's name included: its head may be called with anything"
    (is (re-find #"what \?x is"
                 (refusal (bad-law nil '[(low ?x)] '[[(low ?x) [?x :val/grade 3]]]))))
    (is (nil? (refusal (bad-law nil '[(low ?x)] '[[(low ?x) (is ?x Bolt) [?x :val/grade 3]]])))))
  (testing "the ?e of a membership body, and nothing else in it"
    (is (nil? (refusal '(fukan.canvas.core.structure/defstructure Bad "d"
                          (eq [[?e :val/wheels 2]]) (sub Vehicle)))))
    (is (re-find #"what \?o is"
                 (refusal '(fukan.canvas.core.structure/defstructure Bad "d"
                             (eq [[?e :val/wheels ?w] [?o :val/wheels ?w]]) (sub Vehicle)))))))

(deftest what-a-body-says-holds-inside-it
  (let [sdefs    s/structure-by-tag
        resolved #(attribute/resolve-clauses sdefs %)
        grade    :fukan.canvas.core.attribute-test.Bolt/grade]
    (is (= [(list 'is '?x ::Bolt) (list 'not ['?x grade 1]) (list 'not-join ['?x] ['?x grade '?g])]
           (resolved '[(is ?x ::Bolt) (not [?x :val/grade 1]) (not-join [?x] [?x :val/grade ?g])]))
        "a negation reads what the body around it says")
    (is (thrown? clojure.lang.ExceptionInfo
                 (resolved '[(not (is ?x ::Bolt)) [?x :val/grade 1]]))
        "but says nothing to it")
    (is (thrown? clojure.lang.ExceptionInfo
                 (resolved '[(is ?g ::Bolt) (not-join [?x] [?x :entity/id ?i] [?g :val/grade 1])]))
        "a variable a not-join is not joined on is another variable")
    (is (= (resolved '[(is ?x ::Bolt) [?x :val/grade 1]])
           (resolved (resolved '[(is ?x ::Bolt) [?x :val/grade 1]]))))))

(deftest a-datom-is-not-written-under-a-short-name
  (let [d (model)]
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"a slot's short name"
                          (mirror/insert-datoms d [[9000 :structure/of ::Bolt] [9000 :val/grade 3]]))
        "it would be stored where no clause reads it")
    (mirror/insert-datoms d [[9000 :structure/of ::Bolt] [9000 :fukan.canvas.core.attribute-test.Bolt/grade 3]
                             [9000 :val/extracted true]])
    (is (= #{3 4 10} (names d '[:find ?g :where (is ?x ::Bolt) [?x :val/grade ?g]])))))

(deftest a-slot-may-not-take-a-kernel-stamps-name
  (is (re-find #"what the build itself stamps"
               (refusal '(fukan.canvas.core.structure/defstructure Bad "d" {:plane :string})))))
