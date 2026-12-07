(ns fukan.cozo.digest-test
  "Every node the build writes carries a stored identity and content digest, and the build refuses
   the two inputs that used to load silently: a relation end naming no node, and two distinct roots
   sharing an id. The recorded digests below are the values this build stores today — a change that
   moves one moves what every consumer holding a recorded digest sees, so it must be deliberate."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.string :as str]
            [fukan.canvas.core.structure :as s :refer [defstructure]]
            [fukan.canvas.core.substrate :as sub]
            [fukan.common.extraction.core :as tc]
            [fukan.cozo.build :as build]
            [fukan.cozo.query :as cq]))

(defstructure Part
  "A part, and the parts it holds."
  {:holds [:* Part]})

(Part wheel "Turns." {})
(Part car "Holds wheels." {:holds [wheel]})

(def ^:private digest-of-id
  '[:find [?d ...] :in $ % ?id :where (identity ?n ?id) (digest ?n ?d)])

(defn- digest-of [db id]
  (first (cq/q digest-of-id db (s/vocab-rules) id)))

(defn- authored-model []
  (build/model->cozo ['fukan.cozo.digest-test] {:roots []}))

(defn- extracted-model []
  (build/model->cozo [] {:planes {"code" (:roots (tc/extract-roots ["test/fixtures/target/sample.clj"]))}}))

(deftest a-recorded-digest-is-the-one-the-build-stores
  (testing "an authored node"
    (is (= "07e81d038c59e6e7e00c2ea4d8665bf55423978573cd63a8c224f5e382f2968a"
           (digest-of (authored-model) "fukan.cozo.digest-test/car"))))
  (testing "an extracted function"
    (is (= "d92c7add6bd9372553639109d2e7fe10d942bbf80822008b04b8a08bf26613db"
           (digest-of (extracted-model) "sample/beta")))))

(deftest every-node-carries-a-digest
  (let [db (authored-model)]
    (is (= []
           (cq/q '[:find [?id ...] :in $ % :where (identity ?n ?id) [?n :structure/of _]
                   (not-join [?n] (digest ?n _))]
                 db (s/vocab-rules)))
        "authored and grammar-reflected nodes alike")))

(deftest a-digest-moves-with-its-own-content-only
  (let [db1 (authored-model)
        db2 (with-redefs [wheel (assoc @#'wheel :doc "Turns, quietly.")]
              (build/model->cozo ['fukan.cozo.digest-test] {:roots []}))]
    (is (not= (digest-of db1 "fukan.cozo.digest-test/wheel") (digest-of db2 "fukan.cozo.digest-test/wheel"))
        "rewording a doc moves that node's digest")
    (is (= (digest-of db1 "fukan.cozo.digest-test/car") (digest-of db2 "fukan.cozo.digest-test/car"))
        "and not the digest of a node that only references it")))

(deftest an-arriving-digest-is-replaced-by-the-computed-one
  (let [roots  (:roots (tc/extract-roots ["test/fixtures/target/sample.clj"]))
        id     (ffirst roots)
        build  (fn [scalars]
                 (build/model->cozo [] {:planes {"code" (assoc-in (vec roots) [0 1 :scalars]
                                                                  (merge (get-in (vec roots) [0 1 :scalars]) scalars))}}))
        honest (digest-of (build {}) id)]
    (is (= honest (digest-of (build {:digest/self "stale"}) id))
        "a producer root carrying its own :digest/self does not keep it")
    (is (= honest (digest-of (build {:digest/self nil}) id))
        "nor does one carrying a nil :digest/self go unstamped")))

(deftest an-extracted-function-carries-its-source-digest
  (let [db (extracted-model)]
    (is (= #{"sample" "sample/alpha" "sample/beta" "sample/delta"}
           (set (cq/q '[:find [?id ...] :in $ % :where (identity ?n ?id) [?n :digest/source _]]
                      db (s/vocab-rules)))))))

(deftest identity-and-digest-read-stored-attributes-directly
  (let [[lines body] (cq/compile-body '[(identity ?n ?id) (digest ?n ?d)] [] (cq/vocab-index) '[?n ?id ?d])]
    (is (re-find #"\*t_str\[[^\]]*'entity/id'" body))
    (is (re-find #"\*t_str\[[^\]]*'digest/self'" body))
    (is (not-any? #(re-find #"^(identity|digest)\[" %) lines)
        "neither is emitted as a rule: each is one body, inlined at its call")))

(defn- fact [tag nm clauses]
  (sub/->InstanceValue tag nm nil nil clauses false))

(deftest a-dangling-reference-is-refused
  (let [roots [["x/a" (fact :fukan.cozo.digest-test/Part "a"
                            [{:rk :holds :card :many :targets [(sub/->Ref "x/nowhere")]}])]]
        e     (try (build/model->cozo [] {:roots roots}) nil
                   (catch clojure.lang.ExceptionInfo e e))]
    (is (some? e) "the build throws")
    (is (= :dangling-reference (:refused (ex-data e))))
    (is (= [{:from "x/a" :slot :holds :missing "x/nowhere"}] (:dangling (ex-data e)))
        "naming the referring node, the slot and the missing id")
    (is (str/includes? (ex-message e) "x/a :holds → x/nowhere"))))

(deftest an-id-collision-is-refused
  (testing "two distinct roots under one id"
    (let [e (try (build/model->cozo [] {:roots [["x/a" (fact :fukan.cozo.digest-test/Part "a" [])]
                                                ["x/a" (fact :fukan.cozo.digest-test/Part "b" [])]]})
                 nil
                 (catch clojure.lang.ExceptionInfo e e))]
      (is (= :id-collision (:refused (ex-data e))))
      (is (= [{:id "x/a" :roots ["(Part a)" "(Part b)"]}] (:collisions (ex-data e))) "naming both")))
  (testing "two values sharing an id are one value, not a collision"
    (let [v (sub/->InstanceValue :fukan.cozo.digest-test/Part nil nil {:val/n 1} [] true)]
      (is (some? (build/model->cozo [] {:roots [["v" v] ["v" (assoc v :scalars {:val/n 1})]]}))))))
