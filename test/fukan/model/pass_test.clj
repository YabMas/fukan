(ns fukan.model.pass-test
  "A sort names the pass that evaluates one of its slots, and a build holding an instance that fills
   the slot runs it: found from the declaration, never from what happens to be loaded."
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.canvas.core.structure :as s :refer [defstructure]]
            [fukan.canvas.core.substrate :as sub]
            [fukan.common.vocab.role]
            [fukan.fabric.generic]
            [fukan.model.pipeline :as pipeline]))

(def ran (atom 0))

(def counting
  "A pass that derives one empty plane and counts its runs."
  {:produce (fn [_] (swap! ran inc) {"counted" []})})

(defstructure Counted "Evaluated by a pass."
  {:by [:? :string]}
  (pass :by counting))

(defstructure CountedToo "A species: its genus's slot is evaluated as the genus's is."
  (sub Counted))

(defstructure Orphaned "Evaluated by a pass nothing defines."
  {:by [:? :string]}
  (pass :by nowhere.at-all/pass))

(defn- held [tag scalars]
  {"facts" [["one" (sub/->InstanceValue tag "one" nil scalars [] false)]]})

(deftest the-fabric-s-statements-name-their-passes
  (is (= [{:slot :derive :by 'fukan.fabric.players/pass}] (:passes (s/structure-by-tag :fukan.common.vocab.role/Role))))
  (is (= [{:slot :select :by 'fukan.fabric.instantiation/pass}] (:passes (s/structure-by-tag :fukan.fabric.generic/Generic)))))

(deftest an-instance-that-fills-the-slot-asks-for-the-pass
  (reset! ran 0)
  (is (= {} (pipeline/produced-planes [] (held ::Counted {}))) "an unfilled slot asks for nothing")
  (is (= 0 @ran))
  (is (= {"counted" []} (pipeline/produced-planes [] (held ::Counted {:val/by "x"}))))
  (is (= 1 @ran))
  (testing "a species of the sort as the sort itself"
    (is (= {"counted" []} (pipeline/produced-planes [] (held ::CountedToo {:val/by "x"}))))
    (is (= 2 @ran))))

(deftest a-build-without-the-pass-is-refused
  (is (thrown-with-msg? clojure.lang.ExceptionInfo #"one is evaluated by nowhere.at-all/pass"
                        (pipeline/produced-planes [] (held ::Orphaned {:val/by "x"}))))
  (testing "an instance that leaves the slot unfilled needs none"
    (is (= {} (pipeline/produced-planes [] (held ::Orphaned {}))))))

(deftest a-pass-is-of-a-slot-the-sort-declares
  (is (thrown? Throwable (eval '(fukan.canvas.core.structure/defstructure Misnamed "x" {:a [:? :string]} (pass :b x/y))))))
