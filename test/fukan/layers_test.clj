(ns fukan.layers-test
  "Fukan's own layers (`canvas.architecture.layers`) over every source root of the repository: the
   check `fukan.cli check --spec-dirs canvas --src <roots>` makes, and what it cannot say of itself:
   that no declared reach is idle, and that a namespace the tier-loading prefixes catch is one of
   the two they are for."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [fukan.canvas.core.structure :as s]
            [fukan.cozo.db :as db]
            [fukan.cozo.law :as law]
            [fukan.cozo.query :as cq]
            [fukan.infra.model]
            [fukan.model.extraction :as extraction]
            [fukan.model.pipeline :as pipeline]))

(def roots
  "Every source root of the repository: fukan's three, the resource library's, Lexicon's and
  verdict's."
  ["src" "common" "fabric" "resource/src" "lexicon/src" "lexicon/verdict/src"])

;; the composition root's extractor, whatever another test registered in its place
(use-fixtures :once
  (fn [t]
    (let [was @@#'extraction/fact-extractor]
      (extraction/register-fact-extractor! @#'fukan.infra.model/extract-project-facts)
      (try (t) (finally (extraction/register-fact-extractor! was))))))

(defn- rows [db query] (cq/q query db (s/vocab-rules)))

(deftest every-namespace-is-in-one-layer-and-reaches-what-it-declares
  (let [db (pipeline/build-model roots)]
    (try
      (is (= [] (law/check db)) "every law holds over the whole repository, the layers' among them")
      (let [placed   (rows db '[:find ?n ?g :in $ %
                                :where (in-region ?ns ?r) [?ns :entity/name ?n] [?r :entity/name ?g]])
            all      (set (map first (rows db '[:find ?n :in $ %
                                                :where (is ?ns :fukan.common.extraction.clojure.module/Ns)
                                                       [?ns :entity/name ?n]])))
            region   (into {} placed)
            realized (into #{} (for [[a b] (rows db '[:find ?an ?bn :in $ %
                                                      :where (ns-depends ?a ?b)
                                                             [?a :entity/name ?an] [?b :entity/name ?bn]])
                                     :let [ra (region a) rb (region b)]
                                     :when (not= ra rb)]
                                 [ra rb]))
            declared (set (rows db '[:find ?an ?bn :in $ %
                                     :where (is ?a :fukan.common.vocab.code.region/Region) (may-depend ?a ?b)
                                            [?a :entity/name ?an] [?b :entity/name ?bn]]))]
        (testing "each namespace is in exactly one region"
          (is (= all (set (map first placed))))
          (is (= (count all) (count placed))))
        (testing "no region declares a reach its code does not use"
          (is (= #{} (reduce disj declared realized))))
        (testing "a prefix that loads a tier catches no namespace of the tier"
          (is (= #{"fukan.common" "fukan.fabric" "fukan.fabric.model"}
                 (set (for [[n g] region
                            :when (and (= "Surface" g)
                                       (or (str/starts-with? n "fukan.common") (str/starts-with? n "fukan.fabric")))]
                        n))))))
      (finally (db/close db)))))

(defn- offending
  "The undeclared dependencies among the namespaces `sources` (`{name [required …]}`)."
  [sources]
  (let [dir (io/file (System/getProperty "java.io.tmpdir") (str "fukan-layers-" (random-uuid)))]
    (doseq [[n requires] sources
            :let [f (io/file dir (str (str/replace (str/replace n "." "/") "-" "_") ".clj"))]]
      (io/make-parents f)
      (spit f (pr-str (cond-> (list 'ns (symbol n))
                        (seq requires) (concat [(cons :require (map (comp vector symbol) requires))])))))
    (let [db (pipeline/build-model (str dir))]
      (try (set (map (fn [row] (vec (take 2 row))) (law/violation-rows db :region/undeclared-dependency)))
           (finally (db/close db)
                    (doseq [f (reverse (file-seq dir))] (io/delete-file f)))))))

(deftest a-layer-that-reaches-past-its-own-is-refused
  (testing "declaring reaches no evaluator, evaluating no reasoning, reasoning neither the world nor a package"
    (is (= #{["fukan.canvas.core.planted" "fukan.cozo.db"]
             ["fukan.cozo.db" "fukan.fabric.calculus"]
             ["fukan.fabric.calculus" "fukan.model.extraction"]
             ["fukan.fabric.calculus" "fukan.common.vocab.code.module"]
             ["lexicon.core" "verdict.model"]}
           (offending {"fukan.canvas.core.planted"      ["fukan.cozo.db"]
                       "fukan.cozo.db"                  ["fukan.fabric.calculus"]
                       "fukan.fabric.calculus"          ["fukan.model.extraction" "fukan.common.vocab.code.module"
                                                         "fukan.canvas.core.planted"]
                       "fukan.model.extraction"         []
                       "fukan.common.vocab.code.module" []
                       "lexicon.core"                   ["verdict.model"]
                       "verdict.model"                  []})))))
