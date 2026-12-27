(ns fukan.common.extraction.spawn-effect-test
  "The `:spawn` effect: a function that starts a process performs it, whichever of the usual ways
   it is written. One fixture per way of starting one, under `test/fixtures/spawn/`."
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.cozo.build :as build]
            [fukan.cozo.query :as cq]
            [fukan.common.extraction.core :as tc]))

(defn- effects
  "`{fn-name #{effect-name …}}` for every extracted function in `path` that performs any effect."
  [path]
  (let [db (build/model->cozo [] (tc/extract-roots [path]))]
    (reduce (fn [m [f e]] (update m f (fnil conj #{}) e))
            {}
            (cq/q '[:find ?fn ?en
                    :where [?f :structure/of :fukan.common.extraction.clojure.operation/Fn]
                           [?f :entity/name ?fn]
                           [?r :rel/from ?f] [?r :rel/kind :performs] [?r :rel/to ?e]
                           (is ?e :fukan.common.vocab.code.effect/Effect) [?e :val/name ?en]]
                  db))))

(defn- performed
  "`{node-name #{effect-name …}}` for every extracted node of any sort in `path` performing one."
  [path]
  (reduce (fn [m [n e]] (update m n (fnil conj #{}) e))
          {}
          (cq/q '[:find ?n ?en
                  :where [?r :rel/kind :performs] [?r :rel/from ?x] [?r :rel/to ?e]
                         [?x :entity/name ?n] (is ?e :fukan.common.vocab.code.effect/Effect) [?e :val/name ?en]]
                (build/model->cozo [] (tc/extract-roots [path])))))

(def ^:private bb-process (delay (effects "test/fixtures/spawn/babashka_process.clj")))

(deftest babashka-process-process-spawns
  (is (= #{"spawn"} (get @bb-process "via-process")) "(p/process …), through the ns alias"))

(deftest babashka-process-shell-spawns
  (is (= #{"spawn"} (get @bb-process "via-shell")) "(shell …), through a :refer"))

(deftest babashka-process-sh-spawns
  (is (= #{"spawn"} (get @bb-process "via-sh")) "(p/sh …)"))

(deftest babashka-process-exec-spawns
  (is (= #{"spawn"} (get @bb-process "via-exec")) "(p/exec …)")
  (is (nil? (get @bb-process "builds-a-command"))
      "a babashka.process var that starts nothing is not a process start"))

(deftest clojure-java-shell-sh-spawns
  (is (= {"via-java-shell" #{"spawn"}} (effects "test/fixtures/spawn/java_shell.clj"))
      "clojure.java.shell/sh is a process start — not the :io the rest of its namespace reads as"))

(deftest process-builder-construction-spawns
  (let [effs (effects "test/fixtures/spawn/process_builder.clj")]
    (testing "every way of constructing one"
      (is (= #{"spawn"} (get effs "via-dot-constructor")) "(ProcessBuilder. …)")
      (is (= #{"spawn"} (get effs "via-new")) "(new ProcessBuilder …)")
      (is (= #{"spawn"} (get effs "via-qualified-constructor")) "(java.lang.ProcessBuilder. …)")
      (is (= #{"spawn"} (get effs "via-method-value-constructor")) "(ProcessBuilder/new …)"))
    (testing "naming the class constructs nothing"
      (is (nil? (get effs "hints-a-builder")) "a ^ProcessBuilder type hint")
      (is (nil? (get effs "tests-for-a-builder")) "(instance? ProcessBuilder x)"))))

(deftest runtime-exec-spawns
  (let [effs (effects "test/fixtures/spawn/runtime_exec.clj")]
    (is (= #{"spawn"} (get effs "via-get-runtime")) "(.exec (Runtime/getRuntime) …)")
    (is (= #{"spawn"} (get effs "via-hinted-runtime")) "(.exec rt …) on a ^Runtime rt")
    (is (nil? (get effs "counts-processors")) "another Runtime method starts nothing")
    (is (nil? (get effs "execs-something-else"))
        "an .exec on a receiver whose class the function does not name is not guessed at")))

(deftest a-start-in-no-function-is-its-method-s-or-its-namespace-s
  (testing "a method performs what its body does; a value's start is its namespace's own"
    (is (= {"fixtures.spawn.outside-functions/start![:call]@fixtures.spawn.outside-functions"      #{"spawn"}
            "fixtures.spawn.outside-functions/start![:construct]@fixtures.spawn.outside-functions" #{"spawn"}
            "fixtures.spawn.outside-functions"                                                     #{"spawn"}}
           (performed "test/fixtures/spawn/outside_functions.clj"))))
  (testing "a construction in a value"
    (is (= {"fixtures.spawn.value-builder" #{"spawn"}} (performed "test/fixtures/spawn/value_builder.clj"))))
  (testing "a method on a library's multimethod is no node, so what it does is its namespace's"
    (is (= {"fixtures.spawn.library-method" #{"spawn"}} (performed "test/fixtures/spawn/library_method.clj")))))

(deftest what-never-runs-performs-nothing
  (is (= {} (performed "test/fixtures/spawn/commented.clj"))
      "a (comment …) form runs never, and one definition's receiver is not another's"))

(deftest a-start-outside-functions-moves-no-digest
  ;; the source digests cover the text an effect is read from, so a verdict traced before methods
  ;; and namespaces carried effects stays current
  (let [digests (fn [roots]
                  (cq/q '[:find ?n ?d :where [?x :digest/self ?d] [?x :entity/name ?n]]
                        (build/model->cozo [] roots)))
        roots   (tc/extract-roots ["test/fixtures/spawn/outside_functions.clj"])
        without (update roots :roots
                        (partial mapv (fn [[id iv]]
                                        [id (cond-> iv
                                              (not= :fukan.common.extraction.clojure.operation/Fn (:tag iv))
                                              (update :clauses (partial filterv #(not= :performs (:rk %)))))])))]
    (is (seq (digests roots)))
    (is (not= roots without))
    (is (= (digests without) (into #{} (filter (into #{} (digests without))) (digests roots))))))
