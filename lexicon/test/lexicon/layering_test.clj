(ns lexicon.layering-test
  "What the library is made of, read from source and never by loading it:
   `lexicon.core`, which requires nothing but `malli.core`;
   `lexicon.install`, the one place a global is touched, which nothing in
   the core requires; and `lexicon.condition`, the language conditions are
   written in, with the cases that say what it means, which stand apart
   from both. Lexicon declares and never evaluates, so nothing here
   may grow another namespace or require without this test, and the
   decision behind it, changing."
  (:require
   [clojure.edn :as edn]
   [clojure.test :refer [deftest is testing]]))

(defn- requires
  "The namespaces the `ns` form of source file `path` requires."
  [path]
  (let [[_ns _name & clauses] (edn/read-string (slurp path))]
    (set (for [clause clauses
               :when (and (seq? clause) (= :require (first clause)))
               spec (rest clause)]
           (if (vector? spec) (first spec) spec)))))

(deftest layering-test
  (testing "the library is the core, the installing and the condition language"
    (is (= #{"core.clj" "install.clj" "condition.clj" "condition_cases.clj"}
           (set (map #(.getName %) (.listFiles (java.io.File. "src/lexicon")))))))
  (testing "which requires only malli.core"
    (is (= '#{malli.core} (requires "src/lexicon/core.clj"))))
  (testing "and installing requires the core and Malli, never the reverse"
    (is (= '#{lexicon.core malli.core malli.registry} (requires "src/lexicon/install.clj"))))
  (testing "the condition language requires nothing of the library's, and its cases nothing at all"
    (is (= '#{clojure.set clojure.string} (requires "src/lexicon/condition.clj")))
    (is (= #{} (requires "src/lexicon/condition_cases.clj"))))
  (testing "nothing of the library requires verdict, which evaluates what it declares"
    (is (= [] (for [f (.listFiles (java.io.File. "src/lexicon"))
                    n (requires (.getPath f))
                    :when (.startsWith (str n) "verdict")]
                [(.getName f) n]))))
  (testing "nor does either require anything of fukan, which a consumer under babashka cannot load"
    (is (= [] (for [dir ["src/lexicon" "verdict/src/verdict"]
                    f   (.listFiles (java.io.File. dir))
                    n   (requires (.getPath f))
                    :when (.startsWith (str n) "fukan")]
                [(.getName f) n])))))
