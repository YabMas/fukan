(ns fukan.fabric.ledger-read-test
  "Reading ledger files (`ledger/read-ledger`): what the records say, and that a trace entry many
   records repeat is held once."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [fukan.fabric.ledger :as ledger]))

(defn- evidence [id subject & trace]
  {:id id :subject subject :aspect :truth :verdict :holds :by "test" :at #inst "2026-12-23"
   :trace (vec trace)})

(defn- file-of ^java.io.File [records]
  (doto (java.io.File/createTempFile "ledger" ".edn")
    (.deleteOnExit)
    (spit (str/join "\n" (map pr-str records)))))

(deftest a-trace-entry-records-repeat-is-held-once
  (let [a      [(evidence "e1" "x" ["x" "dx"] ["y" "dy"])
                (evidence "e2" "y" ["y" "dy"])]
        b      [(evidence "e3" "x" ["x" "dx-later"] ["y" "dy"])]
        files  [(file-of a) (file-of b)]
        [e1 e2 e3 :as read] (ledger/read-ledger files)]
    (is (= (into a b) read) "every record reads as it was written")
    (testing "across records and files"
      (is (identical? (get-in e1 [:trace 1]) (get-in e2 [:trace 0])))
      (is (identical? (get-in e1 [:trace 1]) (get-in e3 [:trace 1]))))
    (testing "an identity read at two digests, and a subject its trace names"
      (is (identical? (get-in e1 [:trace 0 0]) (get-in e3 [:trace 0 0])))
      (is (identical? (:subject e2) (get-in e1 [:trace 1 0]))))
    (is (= (mapv #(select-keys (meta %) [:line]) read) [{:line 1} {:line 2} {:line 1}]))
    (run! io/delete-file files)))
