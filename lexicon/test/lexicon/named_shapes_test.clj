(ns lexicon.named-shapes-test
  "Shapes that name themselves: no id key, a genus, references to several
   shapes or any, invariants on the shape."
  (:require
   [clojure.edn :as edn]
   [clojure.test :refer [deftest is testing]]
   [lexicon.core :as sut]))

(def Holding
  [:map {:lexicon/name :stock.Holding :lexicon/doc "What a library holds."}
   [:stock.Holding/label :string]
   [:stock.Holding/about {:optional true :lexicon/ref :lexicon/any} :string]])

(def Volume
  [:map {:lexicon/name :stock.Volume :lexicon/sub :stock.Holding
         :lexicon/invariants '[{:name :volume/unshelved :doc "a volume stands on a shelf"
                                :violation [(not [?v :stock.Volume/on _])]}]}
   [:stock.Volume/id :string]
   [:stock.Volume/on {:lexicon/ref [:stock.Shelf :stock.Box] :order "kept"} [:sequential :string]]])

(def Shelf [:map {:lexicon/name :stock.Shelf}])
(def Box
  [:map {:lexicon/name :stock.Box :lexicon/value true}
   [:stock.Box/inside {:optional true :lexicon/ref :stock.Box} :string]])

(deftest a-named-shape-is-read-on-its-own
  (testing "with its genus, invariants and attributes, before the shapes it names exist"
    (let [d (sut/describe-shape Volume)]
      (is (= {:name :stock.Volume :sub :stock.Holding} (select-keys d [:name :sub])))
      (is (= [:volume/unshelved] (map :name (:invariants d))))
      (is (= {:key :stock.Volume/on :kind :refs :to [:stock.Shelf :stock.Box] :optional? false
              :schema [:sequential :string] :properties {:order "kept"}}
             (second (:attributes d))))
      (is (= d (edn/read-string (pr-str d))) "plain data")))
  (testing "a key named id is a key like any other, and a shape may have no key"
    (is (= :stock.Volume/id (:key (first (:attributes (sut/describe-shape Volume))))))
    (is (= [] (:attributes (sut/describe-shape Shelf))))))

(deftest a-vocabulary-closes-over-named-shapes
  (let [v (sut/vocabulary [Holding Volume Shelf Box])]
    (is (= #{:stock.Holding :stock.Volume :stock.Shelf} (set (keys (sut/entities v)))))
    (is (= #{:stock.Box} (set (keys (sut/value-shapes v)))) "a value shape may hold itself")
    (is (= (select-keys (sut/describe-shape Volume) [:sub :invariants :attributes])
           (select-keys (get-in (sut/describe v) [:entities :stock.Volume]) [:sub :invariants :attributes]))
        "and is described as it is on its own"))
  (testing "every shape named is one it can see"
    (is (thrown-with-msg? Exception #"is a kind of :stock.Holding, which is not in" (sut/vocabulary [Volume Shelf Box])))
    (is (thrown-with-msg? Exception #"refers to :stock.Box, which is not in" (sut/vocabulary [Holding Volume Shelf]))))
  (testing "a species restates nothing of its genus, and no shape is a kind of itself"
    (is (thrown-with-msg? Exception #"declares \[\"label\"\] again"
                          (sut/vocabulary [Holding [:map {:lexicon/name :stock.Map :lexicon/sub :stock.Holding}
                                                    [:stock.Map/label :string]]])))
    (is (thrown-with-msg? Exception #"which is a kind of it"
                          (sut/vocabulary [[:map {:lexicon/name :a.A :lexicon/sub :a.B}]
                                           [:map {:lexicon/name :a.B :lexicon/sub :a.A}]])))))

(deftest an-entity-may-refer-to-a-named-shape
  (let [loan (fn [to] [:map [:loan/id :int] [:loan/of {:lexicon/ref to} :string]])]
    (is (sut/vocabulary [Shelf (loan :stock.Shelf)]))
    (is (thrown-with-msg? Exception #"a value shape: it has no identity" (sut/vocabulary [Box (loan :stock.Box)]))
        "though not to a named value, which only a named shape points at")))

(deftest what-a-named-shape-refuses
  (is (thrown-with-msg? Exception #"are in its namespace"
                        (sut/describe-shape [:map {:lexicon/name :stock.Map} [:other/label :string]])))
  (is (thrown-with-msg? Exception #"has a parent or a relation"
                        (sut/describe-shape [:map {:lexicon/name :stock.Map}
                                             [:stock.Map/on {:lexicon/ref :stock.Shelf :lexicon/parent true} :string]])))
  (is (thrown-with-msg? Exception #"takes no property"
                        (sut/describe-shape [:map {:lexicon/name :stock.Map :lexicon/kind :x}]))))

(deftest a-query-may-belong-to-no-entity
  (let [reaches '{:name reaches :params [?a ?b] :doc "one after another" :sub near
                  :cases [{:where [(next ?a ?b)]} {:where [(next ?a ?m) (reaches ?m ?b)]}] :own/note 1}]
    (is (= reaches (sut/query reaches)) "carried as written")
    (is (= '{:name near} (sut/query '{:name near})) "one with no body leaves its rows open"))
  (testing "one not of its shape is refused, naming it"
    (doseq [q ['{:params [?a] :where []} '{:name q :where [(p ?a)]} '{:name q :params [a] :where []}
               '{:name q :params [?a] :where [] :cases [{:where []}]} '{:name q :params [?a] :cases []}
               '{:name q :sub :near}]]
      (is (thrown-with-msg? Exception #"is not declared" (sut/query q)) (pr-str q)))))
