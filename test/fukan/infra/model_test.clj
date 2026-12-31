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

(deftest an-extraction-its-tree-moved-under-is-not-remembered
  (let [remembered (var-get #'fukan.infra.model/remembered-roots)
        cache      (temp-dir "fukan-cache")
        src        (temp-dir "fukan-src")
        file       (str src "/one.clj")
        real       #((requiring-resolve 'fukan.common.extraction.core/extract-roots) %)
        whole      "(ns one)\n\n(defn f [xs] (map inc xs))\n"]
    (with-redefs [fukan.infra.model/remembered-dir (constantly (java.io.File. cache "fukan-extraction"))]
      (spit file whole)
      (remembered (fn [paths] (spit file "(ns one)\n") (real paths)) [src])
      (spit file whole)
      (testing "the tree the key named reads as itself, not as what it was while it was extracted"
        (is (= (real [src]) (remembered real [src])))))))

(deftest a-tree-under-a-cache-directory-is-read-whole
  (testing "two trees that sit below a `.cache` and differ are two keys, and neither is the key of an
            empty tree"
    (let [key   (var-get #'fukan.infra.model/remembered-key)
          cache (java.io.File. (temp-dir "fukan-home") ".cache")
          tree  (fn [nm body]
                  (let [d (java.io.File. cache nm)]
                    (.mkdirs (java.io.File. d "src"))
                    (when body (spit (str d "/src/one.clj") body))
                    d))
          keys  [(key (tree "a" "(ns one)\n\n(defn f [xs] (map inc xs))\n") ["src"])
                 (key (tree "b" "(ns one)\n\n(defn f [xs] (map dec xs))\n") ["src"])
                 (key (tree "empty" nil) ["src"])]]
      (is (every? some? keys))
      (is (apply distinct? keys))
      (testing "and the same tree outside of one is the same key"
        (let [out (temp-dir "fukan-tree")]
          (.mkdirs (java.io.File. out "src"))
          (spit (str out "/src/one.clj") "(ns one)\n\n(defn f [xs] (map inc xs))\n")
          (is (= (first keys) (key out ["src"]))))))))

(deftest a-tree-is-remembered-wherever-it-is-checked-out
  (testing "the same files under the same relative path, in two directories, are one key: the
            second checkout reads back what the first kept, as a change's base checked out
            afresh for one reading does"
    (let [key (var-get #'fukan.infra.model/remembered-key)
          a   (temp-dir "fukan-tree-a")
          b   (temp-dir "fukan-tree-b")]
      (doseq [d [a b]]
        (.mkdirs (java.io.File. d "src"))
        (spit (str d "/src/one.clj") "(ns one)\n\n(defn f [xs] (map inc xs))\n"))
      (is (some? (key a ["src"])))
      (is (= (key a ["src"]) (key b ["src"])))
      (testing "a clj-kondo directory holding only its cache configures nothing, so it names nothing"
        (.mkdirs (java.io.File. b ".clj-kondo/.cache/v1"))
        (spit (str b "/.clj-kondo/.cache/v1/x") "cached")
        (is (= (key a ["src"]) (key b ["src"]))))
      (testing "and a changed file is still a new key"
        (spit (str b "/src/one.clj") "(ns one)\n\n(defn f [xs] (map dec xs))\n")
        (is (not= (key a ["src"]) (key b ["src"])))))))
