(ns fukan.common.vocab.code.region-scale-test
  "What region membership COSTS as a model's prefixes and namespaces both grow.

   `region-claims` tested every prefix against every namespace, so it cost their product. On brian,
   whose design names 1,500 prefixes over 2,100 namespaces, a rule of the same shape took 23 s of a
   64 s check (2026-12-23). A namespace has only as many names above it as its name has segments, so
   `claimable` derives those and a prefix is looked up in them. This model has brian's size."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [fukan.canvas.core.structure :as s]
            [fukan.canvas.core.substrate :as sub]
            [fukan.cozo.build :as build]
            [fukan.cozo.query :as cq]
            ;; the composition root — registers the Clojure FACT extractor and the Cozo check engine
            [fukan.infra.model]
            [fukan.common.extraction.clojure.module :as clj-module]
            [fukan.common.vocab.code.region :as region]
            [fukan.common.vocab.code.region-test :as region-test]))

(def ^:private areas 300)

(def ^:private names
  "Seven namespaces in each area: its root, and six below it. `app.area1` spells
   the start of `app.area10`, and must not claim it."
  (vec (for [i (range areas)
             tail ["" ".core" ".store" ".ui" ".ui.page" ".ui.form" ".ui.form.field"]]
         (str "app.area" i tail))))

(def ^:private prefixes
  "Five prefixes in each area, one of them ending in the `.` that claims only what lies below."
  (vec (for [i (range areas), tail ["" "." ".ui" ".ui.form" ".gone"]]
         (str "app.area" i tail))))

(defn- node [tag nm slots]
  (sub/->InstanceValue tag nm nil {}
                       (vec (for [[rk card targets] slots] {:rk rk :card card :targets targets}))
                       false))

(defn- model []
  (build/instances->cozo
    (vec (concat (for [n names] [(str "ns/" n) (node ::clj-module/Ns n [])])
                 (for [p prefixes]
                   [(str "region/" p)
                    (node ::region/Region p
                          [[:prefix :many [(s/value-literal->iv ::region/NsPrefix p)]]])])))))

(defn- area [n] (second (str/split n #"\.")))

(deftest membership-costs-what-the-names-cost
  (let [db    (model)
        by-ns (group-by area prefixes)
        t0    (System/nanoTime)
        rows  (set (cq/q '[:find ?n ?p :in $ % :where (region-claims ?ns ?r ?p) [?ns :entity/name ?n]]
                         db (s/vocab-rules)))
        secs  (/ (- (System/nanoTime) t0) 1e9)]
    (testing "every claim `claims?` makes, and no other"
      (is (= (set (for [n names, p (by-ns (area n)) :when (region-test/claims? p n)]
                    [n p]))
             rows)))
    (testing "in a small part of the time the product takes"
      (is (< secs 1.5) (str "it took " secs " s")))))
