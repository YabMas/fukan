(ns fukan.fabric.facts-test
  "Facts a caller produced elsewhere: read into roots on the plane named, at the level that names
   it, joined to the ledger by their identities — and refused, naming the file, when they are not
   facts about declared sorts."
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]
            [fukan.cozo.query :as cq]
            [fukan.fabric.facts :as facts]
            [fukan.fabric.support :as f]
            [fukan.fabric.reference-model]))

(def ^:private nss '[fukan.fabric.reference-model])

(defn- facts-file
  [nodes]
  (doto (io/file (System/getProperty "java.io.tmpdir") (str "fabric-facts-" (System/nanoTime) ".edn"))
    (spit (pr-str nodes))))

(defn- refusal
  [nodes]
  (try (facts/read-facts (facts-file nodes)) nil (catch clojure.lang.ExceptionInfo e (ex-message e))))

(def ^:private goal
  [{:sort :fukan.fabric.claim/Claim :id "intent/w1#1" :doc "the summary is one line"
    :slots {:kind "guarantee" :source "judged" :reads ["intent/w1"]}}])

(deftest facts-become-nodes-on-their-plane
  (let [db (f/build nss [] (facts/planes {"intent" [(facts-file goal)]}))
        row (first (cq/q '[:find ?doc ?k ?p :in $ :where (is ?n :fukan.fabric.claim/Claim) [?n :entity/id "intent/w1#1"] [?n :entity/doc ?doc]
                           [?n :val/kind ?k] [?n :val/plane ?p]]
                         db))]
    (is (= ["the summary is one line" "guarantee" "intent"] row)
        "the node carries its doc and scalars, and is labelled with the plane it was put on")))

(deftest facts-are-refused-naming-why
  (testing "a sort nothing declares"
    (is (re-find #"no loaded vocabulary declares" (str (refusal [{:sort :no.such/Sort :id "x"}])))))
  (testing "a slot the sort lacks"
    (is (re-find #"has no slot for" (str (refusal [{:sort :fukan.fabric.claim/Claim :id "x" :slots {:colour "red"}}])))))
  (testing "an element slot named by something other than an identity"
    (is (re-find #"not an identity string" (str (refusal [{:sort :fukan.fabric.claim/Claim :id "x" :slots {:reads [:k]}}])))))
  (testing "two nodes with one id"
    (is (re-find #"names two nodes" (str (refusal [{:sort :fukan.fabric.claim/Claim :id "x"}
                                                    {:sort :fukan.fabric.claim/Claim :id "x"}])))))
  (testing "not a vector of nodes"
    (is (re-find #"not a facts file" (str (refusal {:id "x"}))))))

(deftest the-reading-names-what-a-trace-may-hold
  (let [db (f/build nss [] (facts/planes {"intent" [(facts-file goal)]}))
        r  ((requiring-resolve 'fukan.fabric.liveness/report) db {:code? false})]
    (is (= (f/digest db "intent/w1#1") (get-in r [:digests "intent/w1#1"]))
        "a produced node's digest is in the reading, as the model holds it")
    (is (some? (get-in r [:digests (f/id #'fukan.fabric.reference-model/cart)]))
        "and so is a declared element's")))

(deftest facts-are-held-to-their-sorts-slots
  (testing "a value its slot's type refuses"
    (is (re-find #"with \"nonsense\", which is not"
                 (str (refusal [{:sort :fukan.fabric.claim/Claim :id "x"
                                 :slots {:kind "nonsense" :source "judged" :reads ["y"]}}])))))
  (testing "a required slot left empty"
    (is (re-find #"leaves :reads empty"
                 (str (refusal [{:sort :fukan.fabric.claim/Claim :id "x" :slots {:kind "guarantee" :source "judged"}}]))))
    (is (re-find #"leaves :reads empty"
                 (str (refusal [{:sort :fukan.fabric.claim/Claim :id "x"
                                 :slots {:kind "guarantee" :source "judged" :reads []}}])))))
  (testing "several values in a slot holding one"
    (is (re-find #"which holds one, with 2"
                 (str (refusal [{:sort :fukan.fabric.claim/Claim :id "x"
                                 :slots {:kind "guarantee" :source "judged" :reads ["y"] :owner ["a" "b"]}}]))))))

(deftest a-name-nothing-answers-to-is-flagged
  (let [db (f/build nss [] (facts/planes {"intent" [(facts-file [{:sort :fukan.fabric.claim/Claim :id "c"
                                                                   :slots {:kind "guarantee" :source "judged"
                                                                           :reads ["no.such/element"]}}])]}))
        r  ((requiring-resolve 'fukan.fabric.liveness/report) db {:code? false})]
    (is (= ["no.such/element"] (get-in r [:flags :unresolved])))))
