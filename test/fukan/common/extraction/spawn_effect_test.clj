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
                           [?e :val/name ?en]]
                  db))))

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
