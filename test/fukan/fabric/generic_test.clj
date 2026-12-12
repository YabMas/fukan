(ns fukan.fabric.generic-test
  "Generic claims on `fukan.fabric.reference-model.generic`: an instance is wanted while its
   generic's holder is, whatever wants its element; it is live, due or moot like any claim; its form
   is its generic's; the laws refuse an instance that reads beyond its element, differs from its
   generic, or repeats one — and a generic with no selection. A role names its players without
   moving them."
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.canvas.core.structure :as s]
            [fukan.cozo.law :as law]
            [fukan.cozo.query :as cq]
            [fukan.fabric.support :as f]
            [fukan.fabric.reference-model.generic]
            [fukan.fabric.reference-model.generic-bare]))

(def ^:private nss '[fukan.fabric.reference-model.generic])

(defn- i [sym] (f/id (ns-resolve 'fukan.fabric.reference-model.generic sym)))

(defonce ^:private model
  (delay
    (let [db0 (f/build nss [])]
      (f/build nss [(f/evidence db0 "e-logs-a" (i 'logs-a) :holds 10)
                    (f/evidence db0 "f-terse" (i 'terse) :holds 10 :aspect :form)
                    (f/evidence db0 "f-bundled" (i 'bundled) :fails 10 :aspect :form)
                    {:id "r-logs-c" :aim (i 'logs-c) :against :demand :by "test" :at (f/at 5)
                     :text "c is no handler any more"}]))))

(defn- db [] @model)

(deftest an-instance-is-wanted-through-its-generic
  (testing "the holder is wanted, so its instances are — though nothing else wants a, b or c"
    (is (contains? (f/names (db) :wanted) "holder"))
    (is (not-any? #{"a" "b" "c"} (f/names (db) :wanted)))
    (is (every? (f/names (db) :wanted) ["logs-a" "logs-b" "terse-a" "bundled-a"])))
  (testing "a generic whose holder nothing wants leaves its instances unwanted: moot"
    (is (contains? (f/names (db) :moot) "dormant-a"))))

(deftest an-instance-reads-as-any-claim
  (testing "judged and holding: live"
    (is (contains? (f/names (db) :live) "logs-a")))
  (testing "never judged: due — an element not built yet reads the same, with no status of its own"
    (is (contains? (f/names (db) :due) "logs-b")))
  (testing "its demand disputed: not wanted, so moot — still bound to its generic"
    (is (contains? (f/names (db) :moot) "logs-c"))))

(deftest an-instance-takes-its-generic-s-form
  (testing "the generic judged well-formed: its instance is formed, judged nowhere itself"
    (is (contains? (f/names (db) :formed) "terse-a")))
  (testing "the generic judged compound: its instance is compound, never live"
    (is (contains? (f/names (db) :compound) "bundled-a"))
    (is (not (contains? (f/names (db) :live) "bundled-a"))))
  (testing "the generic not judged for form: neither"
    (is (not (contains? (f/names (db) :formed) "logs-a")))))

(deftest the-laws-on-generics-and-instances
  (is (= #{[:fabric/instance-reads-beyond-its-element ["logs-d-wide" "svc"]]
           ;; …which is outside d's interior, so L9 refuses it too
           [:fabric/footprint ["logs-d-wide" "svc"]]
           [:fabric/instance-unlike-its-generic ["logs-e" "logs"]]
           [:fabric/instance-unlike-its-generic ["logs-e-again" "logs"]]
           [:fabric/instance-twice ["logs-e" "logs-e-again"]]
           [:fabric/generic-unselected ["unselected"]]}
         (set (for [v (law/check (db))
                    row (:offenders v)]
                [(:key v) (mapv #(:entity/name (cq/entity (db) %)) row)])))))

(deftest a-role-adds-no-structure
  (let [bare (f/build '[fukan.fabric.reference-model.generic-bare] [])]
    (testing "a role names its players by an edge from the role, so a player's digest is the one it
              has where no role names it"
      (is (= (f/digest bare "fukan.fabric.reference-model.generic-bare/a")
             (f/digest (db) (i 'a)))))
    (testing "and contains nothing: no player is inside it"
      (is (empty? (cq/q '[:find ?x :in $ % :where (contains ?r ?x) [?r :entity/name "handlers"]]
                        (db) (s/vocab-rules)))))))
