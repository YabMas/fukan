(ns fukan.infra.model-test
  "The composition root's remembered extraction: a key that recurs answers what extraction would,
   and a key that moves extracts again."
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.infra.model]))

(defn- temp-dir [prefix]
  (str (java.nio.file.Files/createTempDirectory prefix (make-array java.nio.file.attribute.FileAttribute 0))))

(deftest a-remembered-extraction-answers-as-extraction-does
  (let [remembered (var-get #'fukan.infra.model/remembered-roots)
        cache      (temp-dir "fukan-cache")
        src        (temp-dir "fukan-src")
        file       (str src "/one.clj")
        runs       (atom 0)
        extract    (fn [paths] (swap! runs inc) ((requiring-resolve 'fukan.common.extraction.core/extract-roots) paths))]
    (with-redefs [fukan.infra.model/remembered-dir (constantly (java.io.File. cache "fukan-extraction"))]
      (spit file "(ns one)\n\n(defn f [xs] (map #(inc %) xs))\n")
      (let [fresh (extract [src])
            first (remembered extract [src])
            again (remembered extract [src])]
        (testing "the first reading extracts, the second reads back what it kept"
          (is (= 2 @runs))
          (is (= fresh first again)))
        (testing "a changed file is a new key, so it is extracted again"
          (spit file "(ns one)\n\n(defn f [xs] (map #(dec %) xs))\n")
          (let [changed (remembered extract [src])]
            (is (= 3 @runs))
            (is (not= first changed))
            (is (= (extract [src]) changed))))))))
