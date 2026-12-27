(ns fukan.cozo.digest-test
  "Every node the build writes carries a stored identity and content digest, and the build refuses
   the two inputs that used to load silently: a relation end naming no node, and two distinct roots
   sharing an id. The recorded digests below are the values this build stores today — a change that
   moves one moves what every consumer holding a recorded digest sees, so it must be deliberate."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.string :as str]
            [fukan.canvas.core.assemble :as assemble]
            [fukan.canvas.core.structure :as s :refer [defstructure]]
            [fukan.canvas.core.substrate :as sub]
            [fukan.common.extraction.core :as tc]
            [fukan.common.generated-names :as generated-names]
            [fukan.canvas.core.reflect :as reflect]
            [fukan.cozo.build :as build]
            [fukan.cozo.mirror :as mirror]
            [fukan.cozo.query :as cq]))

(defstructure Part
  "A part, and the parts it holds."
  {:holds [:* Part]})

(Part wheel "Turns." {})
(Part car "Holds wheels." {:holds [wheel]})

(defstructure Shelf
  "Holds parts, and names the shelves it is seen from, which its content says already."
  {:holds [:* Part]
   :seen  [:* {:digest false} Shelf]})

(Shelf lower "Holds a wheel." {:holds [wheel]})
(Shelf upper "Holds a car." {:holds [car] :seen [lower]})

(defstructure ^:statement Saying
  "Something said of a part: its docstring is what it says."
  {:of Part})

(defstructure Hearsay
  "A kind of saying — a statement sort's species is one too."
  {}
  (sub Saying))

(Saying turns "The wheel turns." {:of wheel})
(Hearsay rumbles "The car rumbles." {:of car})

(def ^:private digest-of-id
  '[:find [?d ...] :in $ % ?id :where (identity ?n ?id) (digest ?n ?d)])

(defn- digest-of [db id]
  (first (cq/q digest-of-id db (s/vocab-rules) id)))

(defn- digest-with-doc-of [db id]
  (first (cq/q '[:find [?d ...] :in $ % ?id :where (identity ?n ?id) (digest-with-doc ?n ?d)]
               db (s/vocab-rules) id)))

(defn- authored-model []
  (build/model->cozo ['fukan.cozo.digest-test] {:roots []}))

(defn- extracted-model []
  (build/model->cozo [] {:planes {"code" (:roots (tc/extract-roots ["test/fixtures/target/sample.clj"]))}}))

(deftest a-recorded-digest-is-the-one-the-build-stores
  (testing "an authored node"
    (is (= "4f7e45b937b575304b8f2b6d44d660dd511d5584f5bba2d00cbdf16f7f931350"
           (digest-of (authored-model) "fukan.cozo.digest-test/car"))))
  (testing "an authored node's digest with its docstring is the digest it had before docstrings left
            digests — what a record traced then names"
    (is (= "e43059ed865a6c945b5a4406d48b1f607c97f946af2d91d4573b5cda896eb7a7"
           (digest-with-doc-of (authored-model) "fukan.cozo.digest-test/car"))))
  (testing "an extracted function"
    (is (= "7559d76f21ad09c905b5ea57bf4db3db7e177660b21e8ef81c9ea9cd9a739435"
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
    (is (= (digest-of db1 "fukan.cozo.digest-test/wheel") (digest-of db2 "fukan.cozo.digest-test/wheel"))
        "rewording a docstring moves no digest: a docstring is presentation")
    (is (not= (digest-with-doc-of db1 "fukan.cozo.digest-test/wheel")
              (digest-with-doc-of db2 "fukan.cozo.digest-test/wheel"))
        "but it moves the digest with the docstring, so a record traced at the old one is stale")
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

(deftest a-node-scalar-is-never-read-as-a-reference
  (let [d (fn [v] (assemble/node-digest {:entity/id "n" :val/x v} []))]
    (is (not= (d [:entity/id 1]) (d [:entity/id "1"])) "an id's type counts")
    (is (not= (d [:entity/id "a"]) (d [:entity/id "a" "b"])) "and every entry of the vector"))
  (let [d (fn [to] (assemble/node-digest {:entity/id "n"}
                                         [{:rel/id "r" :rel/from [:entity/id "n"] :rel/kind :k :rel/to to}]))]
    (is (not= (d [:entity/id 1]) (d [:entity/id "1"])) "nor do two relation targets of one printed id")))

(deftest a-model-reference-to-a-reflected-node-is-refused
  (testing "the model is written before the grammar, so a model relation can name only a model node"
    (let [roots [["x/a" (fact :fukan.cozo.digest-test/Part "a"
                              [{:rk :holds :card :many :targets [(sub/->Ref "vocabulary:fukan.cozo.digest-test")]}])]]
          e     (try (build/model->cozo ['fukan.cozo.digest-test] {:roots roots}) nil
                     (catch clojure.lang.ExceptionInfo e e))]
      (is (= :dangling-reference (:refused (ex-data e))))
      (is (= [{:from "x/a" :slot :holds :missing "vocabulary:fukan.cozo.digest-test"}] (:dangling (ex-data e)))))))

(deftest a-model-node-under-a-reflected-id-is-refused
  (testing "reflection would hang its edges on the model node and leave its digest describing less"
    (let [e (try (build/model->cozo ['fukan.cozo.digest-test]
                                    {:roots [["vocabulary:fukan.cozo.digest-test" (fact :fukan.cozo.digest-test/Part "v" [])]]})
                 nil
                 (catch clojure.lang.ExceptionInfo e e))]
      (is (= :id-collision (:refused (ex-data e))))
      (is (= ["vocabulary:fukan.cozo.digest-test"] (map :id (:collisions (ex-data e))))))))

(deftest an-id-collision-is-refused
  (testing "two distinct roots under one id"
    (let [e (try (build/model->cozo [] {:roots [["x/a" (fact :fukan.cozo.digest-test/Part "a" [])]
                                                ["x/a" (fact :fukan.cozo.digest-test/Part "b" [])]]})
                 nil
                 (catch clojure.lang.ExceptionInfo e e))]
      (is (= :id-collision (:refused (ex-data e))))
      (is (= [{:id "x/a" :roots ["(Part a)" "(Part b)"]}] (:collisions (ex-data e))) "naming both")))
  (testing "two values sharing an id are one value, not a collision"
    (let [v (sub/->InstanceValue :fukan.cozo.digest-test/Part nil nil {:val/extracted true} [] true)]
      (is (some? (build/model->cozo [] {:roots [["v" v] ["v" (assoc v :scalars {:val/extracted true})]]}))))))

(deftest every-entry-point-refuses
  (testing "the refusals hold on every route that writes nodes, not only model->cozo"
    (let [refused   (fn [f] (try (f) nil (catch clojure.lang.ExceptionInfo e (:refused (ex-data e)))))
          dangling  [["x/a" (fact :fukan.cozo.digest-test/Part "a"
                                  [{:rk :holds :card :many :targets [(sub/->Ref "x/nowhere")]}])]]
          colliding [["x/a" (fact :fukan.cozo.digest-test/Part "a" [])]
                     ["x/a" (fact :fukan.cozo.digest-test/Part "b" [])]]]
      (is (= :dangling-reference (refused #(build/instances->cozo dangling))))
      (is (= :id-collision (refused #(build/instances->cozo colliding))))
      (is (= :dangling-reference
             (refused #(build/maps->cozo [{:entity/id "x/a"}]
                                         [{:rel/id "r" :rel/from [:entity/id "x/a"] :rel/kind :holds
                                           :rel/to [:entity/id "x/nowhere"]}]))))
      (is (= :dangling-reference
             (refused #(build/tx-maps->cozo [{:entity/id "x/a"}
                                             {:rel/id "r" :rel/from [:entity/id "x/a"] :rel/kind :holds
                                              :rel/to [:entity/id "x/nowhere"]}])))))))

(deftest a-reflection-refusal-precedes-every-write
  (testing "a build that reflects throws from reflection before it loads anything"
    (let [loads (atom 0)
          load  mirror/load-datoms]
      (with-redefs [reflect/reflect     (fn [& _] (throw (ex-info "reflection refuses" {:refused :reflection})))
                    mirror/load-datoms  (fn [ds] (swap! loads inc) (load ds))]
        (doseq [[route build-it] {"plane-vars->cozo" #(build/plane-vars->cozo [#'car] {"p" [#'wheel]})
                                  "model->cozo"      #(build/model->cozo ['fukan.cozo.digest-test] {:roots []})}]
          (reset! loads 0)
          (is (= :reflection (try (build-it) nil (catch clojure.lang.ExceptionInfo e (:refused (ex-data e)))))
              route)
          (is (zero? @loads) (str route " wrote nothing")))))))

(deftest every-defining-form-counts-in-a-function-source-digest
  (testing "a `.cljc` defining `f` once per reader-conditional branch: editing EITHER branch moves
            `f`'s source digest, and not its namespace's, which holds no function body"
    (let [dir    (str (java.nio.file.Files/createTempDirectory "fukan-cljc"
                                                               (make-array java.nio.file.attribute.FileAttribute 0)))
          file   (str dir "/twice.cljc")
          digest (fn [clj-body cljs-body]
                   (spit file (str "(ns twice)\n\n#?(:clj (defn f [x] " clj-body ")\n"
                                   "   :cljs (defn f [x] " cljs-body "))\n"))
                   (into {} (for [[id iv] (:roots (tc/extract-roots [dir]))
                                  :when (#{"twice" "twice/f"} id)]
                              [id (get-in iv [:scalars :digest/source])])))
          before (digest "(inc x)" "(dec x)")]
      (is (some? (before "twice/f")))
      (doseq [[branch after] {"clj"  (digest "(+ x 2)" "(dec x)")
                              "cljs" (digest "(inc x)" "(- x 2)")}]
        (is (= (before "twice") (after "twice")) (str branch ": the namespace's stays"))
        (is (not= (before "twice/f") (after "twice/f")) (str branch ": and so does the function's"))))))

(deftest a-function-source-digest-moves-with-what-it-does-not-how-it-is-written
  (testing "rewording a docstring, reflowing or commenting a function leaves its source digest and
            its namespace's; a change to its body or arguments moves the function's alone."
    (let [dir    (str (java.nio.file.Files/createTempDirectory "fukan-doc"
                                                               (make-array java.nio.file.attribute.FileAttribute 0)))
          file   (str dir "/doc.clj")
          digest (fn [src]
                   (spit file (str "(ns doc)\n\n" src "\n"))
                   (into {} (for [[id iv] (:roots (tc/extract-roots [dir]))
                                  :when (#{"doc" "doc/f"} id)]
                              [id (get-in iv [:scalars :digest/source])])))
          before (digest "(defn f\n  \"Adds one.\"\n  [x]\n  (inc x))")]
      (is (some? (before "doc/f")))
      (doseq [[what src] {"docstring reworded" "(defn f\n  \"Returns x plus one.\"\n  [x]\n  (inc x))"
                          "reflowed"           "(defn f \"Adds one.\" [x] (inc x))"
                          "commented"          "(defn f\n  \"Adds one.\"\n  [x]\n  ;; cheap\n  (inc x))"
                          "doc in attr map"    "(defn f\n  {:doc \"Adds one, differently.\"}\n  [x]\n  (inc x))"}]
        (let [after (digest src)]
          (is (= (before "doc/f") (after "doc/f")) (str what ": the function's stays"))
          (is (= (before "doc") (after "doc")) (str what ": and so does the namespace's"))))
      (doseq [[what src] {"body"      "(defn f\n  \"Adds one.\"\n  [x]\n  (+ x 2))"
                          "arguments" "(defn f\n  \"Adds one.\"\n  [x y]\n  (inc x))"}]
        (let [after (digest src)]
          (is (not= (before "doc/f") (after "doc/f")) (str what ": the function's moves"))
          (is (= (before "doc") (after "doc")) (str what ": not the namespace's")))))))

(deftest a-function-source-digest-is-the-same-whatever-was-read-before
  (testing "the reader numbers a `#(…)` argument and a syntax-quote gensym from one counter for the
            whole process; a source digest is taken over the code, so reading more first moves it not"
    (let [dir    (str (java.nio.file.Files/createTempDirectory "fukan-gensym"
                                                               (make-array java.nio.file.attribute.FileAttribute 0)))
          file   (str dir "/gen.clj")
          digest (fn [body]
                   (spit file (str "(ns gen)\n\n(defn f [xs] " body ")\n"))
                   (into {} (for [[id iv] (:roots (tc/extract-roots [dir]))
                                  :when (#{"gen" "gen/f"} id)]
                              [id (get-in iv [:scalars :digest/source])])))
          body   "(map #(inc %) xs) `(let [y# 1] ~(map #(* 2 %) xs))"
          before (digest body)]
      (dotimes [_ 50] (read-string "(fn [] `(x# #(inc %)))"))
      (is (some? (before "gen/f")))
      (is (= before (digest body)) "the function's and the namespace's digests stand")
      (is (not= (before "gen/f") (get (digest (str/replace body "inc" "dec")) "gen/f"))
          "and a change to what it does still moves it"))))

(defn- source-digests-of
  "`[function namespace]` `:digest/source` of a namespace `gen` holding `(defn f …)` with `body`, and
   `body` again in a form that defines nothing (which is the namespace's own text)."
  [body]
  (let [dir (str (java.nio.file.Files/createTempDirectory "fukan-order"
                                                          (make-array java.nio.file.attribute.FileAttribute 0)))]
    (spit (str dir "/gen.cljc") (str "(ns gen)\n\n(defn f [xs] " body ")\n\n(comment " body ")\n"))
    (let [roots (into {} (:roots (tc/extract-roots [dir])))]
      (mapv #(get-in roots [% :scalars :digest/source]) ["gen/f" "gen"]))))

(def ^:private numbered-collections
  "Bodies holding a hash-ordered collection whose order is taken over generated symbols."
  {"a set"                  "(map #(same? #{(:a %) (:b %)}) xs)"
   "a set in a set"         "(map #(same? #{#{(:a %) (:b %)} #{(:c %) (:d %)}}) xs)"
   "a large map's keys"     (str "(map #(hash {" (str/join " " (for [i (range 10)] (str "(k" i " %) " i))) "}) xs)")
   "under a conditional"    "(map #(same? #?(:clj #{(:a %) (:b %)})) xs)"
   "under a tagged literal" "(map #(same? #my/tag #{(:a %) (:b %)}) xs)"
   "syntax-quote gensyms"   "#{`x# `y# `z#}"})

(deftest a-source-digest-does-not-move-with-the-order-numbers-give-a-collection
  (doseq [[what body] numbered-collections]
    (let [digests (vec (for [i (range 24)]
                         (do (dotimes [_ i] (gensym)) (source-digests-of body))))]
      (is (every? some? (first digests)) what)
      (is (= 1 (count (distinct (map first digests)))) (str what ": the function's"))
      (is (= 1 (count (distinct (map second digests)))) (str what ": the namespace's")))))

(deftest a-form-prints-as-the-printer-prints-it-but-for-the-numbers
  (testing "only a set, or a large map, ordered by a generated symbol is spelled another way"
    (let [large (into {} (for [i (range 10)] [(keyword "a" (str "k" i)) i]))
          forms [(read-string "#(f {:a/x % :a/y 1} {:b % :a 1} [% \"p1__1#\" \\c #\"re\" nil] () '%)")
                 (read-string "#(f {% 1 :a 2} #{:c :a :b} {(:k %) {:n/z %}})")
                 (list 'f (assoc large :a/k3 'p1__7#))
                 (tagged-literal 'my/tag {:a/x 'p1__7#})
                 (reader-conditional (list :clj {:a/x 'p1__7#}) false)
                 (reader-conditional (list :clj ['p1__7#]) true)
                 '(f #{"p1__1#" "a" "b"} #{:b :a})]]
      (doseq [ns-maps [true false], form forms]
        (binding [*print-namespace-maps* ns-maps]
          (is (= (generated-names/unnumbered (pr-str form)) (generated-names/printed form))))))))

(deftest a-source-digest-counts-every-element-of-a-collection
  (testing "elements alike but for their numbers are each counted, and different code differs"
    (let [large  (fn [& entries] (str "{" (str/join " " (concat (for [i (range 9)] (str i " " i)) entries)) "}"))
          bodies ["#{`x#}" "#{`x# `x#}" "#{`x# `x# `x#}"
                  (large "`x# :a") (large "`x# :a" "`x# :b") (large "`x# :a" "`x# :c")
                  "(map #(same? #{(:a %) (:b %)}) xs)" "(map #(same? #{(:a %) (:c %)}) xs)"
                  "(map #(same? [(:a %) (:b %)]) xs)" "(map #(same? [(:b %) (:a %)]) xs)"
                  "(map #(same? #{(:a %1) (:b %2)}) xs)" "(map #(same? #{(:a %2) (:b %1)}) xs)"]
          digests (map source-digests-of bodies)]
      (is (= (count bodies) (count (distinct (map first digests)))) "the functions'")
      (is (= (count bodies) (count (distinct (map second digests)))) "the namespaces'"))))

(def ^:private anonymous-signatures
  "Signatures each written with anonymous-function literals, by what they exercise."
  {"%"                "[:=> [:cat [:fn #(pos? %)]] :int]"
   "%1 %2"            "[:=> [:cat [:fn #(< %1 %2)]] :int]"
   "%&"               "[:=> [:cat [:fn #(apply < %1 %&)]] :int]"
   "several"          "[:=> [:cat [:fn #(pos? %)] [:fn #(neg? %)]] [:fn #(zero? %)]]"
   "nested"           "[:=> [:cat [:map [:n [:vector [:maybe [:fn #(pos? %)]]]]]] :int]"
   "properties"       "[:=> [:cat [:map {:gen/fmap #(assoc % :a 1)} [:a {:gen/fmap #(inc %)} :int]]] :int]"
   "guard"            "[:=> [:cat :int] :int [:fn #(= (ffirst %) (second %))]]"
   "several arities"  "[:function [:=> [:cat [:fn #(pos? %)]] :int] [:=> [:cat :int [:fn #(neg? %)]] :int]]"
   "enclosed binding" "[:=> [:cat [:fn #(let [f (fn [x] (< x %))] (f 1))]] :int]"})

(defn- anonymous-model
  "The model extracted from one function per entry of `signatures` (name → the source text of its
   `:malli/schema`), in that order."
  [signatures]
  (let [dir (str (java.nio.file.Files/createTempDirectory "fukan-anonymous"
                                                          (make-array java.nio.file.attribute.FileAttribute 0)))]
    (spit (str dir "/anon.clj")
          (apply str "(ns anon)\n"
                 (for [[nm sig] signatures] (str "(defn ^{:malli/schema " sig "} " nm " [& xs] xs)\n"))))
    (build/model->cozo [] {:planes {"code" (:roots (tc/extract-roots [dir]))}})))

(defn- all-digests [db]
  (into {} (cq/q '[:find ?id ?d :in $ % :where (identity ?n ?id) (digest ?n ?d)] db (s/vocab-rules))))

(defn- signature-id
  "The identity of the signature function `nm` carries, which is its content."
  [db nm]
  (first (cq/q '[:find [?s ...] :in $ % ?id
                 :where (identity ?f ?id) [?r :rel/from ?f] [?r :rel/kind :signature]
                        [?r :rel/to ?sig] (identity ?sig ?s)]
               db (s/vocab-rules) (str "anon/" nm))))

(deftest a-signature-is-the-same-whatever-was-read-before
  (testing "a reader numbers a `#(…)` argument from one counter for the whole process; a signature
            holding one is what was written, so reading more first moves no node of it"
    (doseq [[what sig] anonymous-signatures]
      (let [before (anonymous-model [["f" sig]])]
        (dotimes [_ 50] (read-string "[#(inc %) #(+ %1 %2) #(apply + %&)]"))
        (is (some? (signature-id before "f")) (str what ": the signature is read"))
        (is (= (all-digests before) (all-digests (anonymous-model [["f" sig]])))
            (str what ": every value node keeps its id and digest, and the function its digest")))))
  (testing "nor does another literal written above it in the same file"
    (let [sig (anonymous-signatures "several")
          of  (fn [signatures] (let [db (anonymous-model signatures)]
                                 [(signature-id db "f") (digest-of db "anon/f")]))]
      (is (= (of [["f" sig]])
             (of [["e" "[:=> [:cat [:fn #(even? %)]] :int]"] ["f" sig]]))))))

(deftest different-anonymous-functions-are-different-signatures
  (let [bodies ["#(pos? %)" "#(neg? %)" "#(< %1 %2)" "#(< %2 %1)" "#(< %1 %1)" "#(apply < %&)"
                "#(apply < %1 %&)" "#(= % \"p1__1#\")" "#(= % \"p1__2#\")"]
        id-of  (fn [b] (signature-id (anonymous-model [["f" (str "[:=> [:cat [:fn " b "]] :int]")]]) "f"))
        ids    (map id-of bodies)]
    (is (every? some? ids))
    (is (= (count bodies) (count (distinct ids)))
        "another body, argument order or string literal is another signature")
    (testing "while one function spelled `%` or `%1` is one"
      (is (= (id-of "#(pos? %)") (id-of "#(pos? %1)"))))))

(deftest an-authored-signature-and-an-extracted-one-write-an-anonymous-function-alike
  (testing "the design's form is read by Clojure and the code's by clj-kondo, each numbering for itself"
    (let [sig      "[:=> [:cat [:fn #(apply < %1 %2 %&)]] :int]"
          authored (sub/->InstanceValue ::Part "design" nil {}
                                        [{:rk :signature :card :optional
                                          :targets [(s/value-literal->iv :fukan.common.typing.malli/Schema
                                                                         (read-string sig))]}]
                                        false)
          rels     (:rels (assemble/emit-instances [["design" authored]]))]
      (is (= [(signature-id (anonymous-model [["f" sig]]) "f")]
             (for [r rels :when (= :signature (:rel/kind r))] (second (:rel/to r))))))))

(deftest a-statement-sorts-docstring-is-its-content
  (let [db1 (authored-model)
        db2 (with-redefs [turns   (assoc @#'turns :doc "The wheel turns, quietly.")
                          rumbles (assoc @#'rumbles :doc "The car rumbles, loudly.")]
              (build/model->cozo ['fukan.cozo.digest-test] {:roots []}))]
    (testing "rewording a statement moves its digest: what it says is what it is"
      (is (not= (digest-of db1 "fukan.cozo.digest-test/turns") (digest-of db2 "fukan.cozo.digest-test/turns")))
      (is (not= (digest-of db1 "fukan.cozo.digest-test/rumbles") (digest-of db2 "fukan.cozo.digest-test/rumbles"))
          "and a statement sort's species is a statement sort"))
    (testing "a statement node stores no second digest: its own already counts its docstring"
      (is (nil? (digest-with-doc-of db1 "fukan.cozo.digest-test/turns"))))))

(deftest an-undigested-slot-moves-no-digest
  (let [id     "fukan.cozo.digest-test/upper"
        before (authored-model)
        unseen (with-redefs [upper (update @#'upper :clauses (fn [cs] (filterv #(not= :seen (:rk %)) cs)))]
                 (authored-model))
        empty  (with-redefs [upper (update @#'upper :clauses (fn [cs] (filterv #(not= :holds (:rk %)) cs)))]
                 (authored-model))]
    (testing "its relation is in the model"
      (is (= ["fukan.cozo.digest-test/lower"]
             (cq/q '[:find [?to ...] :in $ % ?id :where (identity ?n ?id) (seen ?n ?m) (identity ?m ?to)]
                   before (s/vocab-rules) id))))
    (testing "and in neither digest, while every other slot's is in both"
      (is (= (digest-of before id) (digest-of unseen id)))
      (is (= (digest-with-doc-of before id) (digest-with-doc-of unseen id)))
      (is (not= (digest-of before id) (digest-of empty id)))
      (is (not= (digest-with-doc-of before id) (digest-with-doc-of empty id))))))

(deftest a-namespace-s-requires-are-in-its-source-digest-alone
  (let [dir    (str (java.nio.file.Files/createTempDirectory "fukan-requires"
                                                             (make-array java.nio.file.attribute.FileAttribute 0)))
        build  (fn [required]
                 (spit (str dir "/lib.clj") "(ns lib)\n\n(def limit 3)\n")
                 (spit (str dir "/user.clj") (str "(ns user.of" (when required " (:require [lib]))") (when-not required ")")
                                                  "\n\n(defn f [x] x)\n"))
                 (tc/extract-roots [dir]))
        node   (fn [roots] (get (into {} (:roots roots)) "user.of"))
        built  (fn [roots] (digest-of (build/model->cozo [] {:planes {"code" (:roots roots)}}) "user.of"))
        with   (build true)
        less   (update with :roots (fn [rs] (mapv (fn [[id iv]]
                                                    [id (update iv :clauses (fn [cs] (filterv #(not= :requires (:rk %)) cs)))])
                                                  rs)))
        none   (build false)]
    (testing "the relation is extracted, and the digest is the one it had before it was"
      (is (seq (:targets (first (filter #(= :requires (:rk %)) (:clauses (node with)))))))
      (is (= (built with) (built less))))
    (testing "and dropping the require still moves it, through the `ns` form"
      (is (not= (built with) (built none))))))
