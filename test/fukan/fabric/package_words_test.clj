(ns fukan.fabric.package-words-test
  "Reasoning knows no package's vocabulary (doc/STACK.md §2). The layer laws see a namespace that
   requires another; a package's word in a query is data, which they do not. So the reasoning's
   source is read for them here, and it is run where no package is loaded."
  (:require [clojure.java.io :as io]
            [clojure.java.shell :as shell]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.tools.reader :as reader]
            [clojure.tools.reader.reader-types :as readers]
            [canvas.architecture.layers]
            [fukan.canvas.core.structure :as s]
            [fukan.common]
            [fukan.fabric]
            [fukan.fabric.calculus]
            [fukan.fabric.liveness]))

(def ^:private regions
  "Each region's name by prefix."
  (into {} (for [[_ v] (ns-interns 'canvas.architecture.layers)
                 :let [iv (when (bound? v) @v)]
                 {:keys [rk targets]} (:clauses iv) :when (= :prefix rk), p targets]
             [(get-in p [:scalars :val/value]) (:name iv)])))

(defn- region-of [n]
  (some->> (keys regions) (filter #(or (= n %) (str/starts-with? n (str % ".")))) seq (apply max-key count) regions))

(def ^:private packages #{"SoftwareVocabulary" "SoftwareExtraction" "TypeDialect" "Areas"})

(defn- declared-in
  "The namespace declaring `sdef`: a relation's own, a sort's by its tag."
  [{:keys [tag ns]}]
  (or ns (namespace tag)))

(def ^:private words
  "`{:package :core}` — the bare words each side declares: its slots, its relations and its sorts."
  (let [said (fn [sdef] (into #{(name (:tag sdef))} (map (comp name :rel)) (:slots sdef)))]
    (reduce (fn [m sdef] (let [r (region-of (str (declared-in sdef)))]
                           (cond (packages r) (update m :package into (said sdef))
                                 r            (update m :core into (said sdef))
                                 :else        m)))
            {:package #{} :core #{}} (s/all-structures))))

(defn- forms [source]
  (let [r (readers/source-logging-push-back-reader source)]
    (binding [reader/*alias-map* (fn [a] (symbol (str "alias." a)))
              reader/*read-eval* false]
      (doall (take-while #(not= ::end %) (repeatedly #(reader/read {:eof ::end :read-cond :allow} r)))))))

(defn- package-words
  "What the code `source` says in a package's words: a keyword of a package's namespace, or — as a
   clause's relation, an attribute or a relation's kind — a bare word only a package declares."
  [source]
  (let [only  (reduce disj (:package words) (:core words))
        local (set (map str (keys (ns-publics 'clojure.core))))
        nodes (tree-seq coll? seq (forms source))
        ;; the clauses: whatever is quoted, and a relation's bodies
        clauses (mapcat #(tree-seq coll? seq %)
                        (filter #(and (seq? %) ('#{quote defrelation} (first %))) nodes))]
    (into (sorted-set)
          (concat
           (for [k nodes :when (and (qualified-keyword? k) (packages (region-of (namespace k))))] (str k))
           (for [c clauses :when (and (seq? c) (symbol? (first c)))
                 :let [w (str/replace (name (first c)) #"[+*]$" "")]
                 :when (and (only w) (not (local w)))]
             (str "(" w " …)"))
           (for [k clauses :when (and (keyword? k) (= "val" (namespace k)) (only (name k)))] (str k))
           (for [c clauses :when (and (vector? c) (= :rel/kind (second c)) (string? (nth c 2 nil)))] (pr-str (nth c 2)))))))

(def ^:private reasoning
  (sort (for [n (map (comp str ns-name) (all-ns)) :when (= "Reasoning" (region-of n))] n)))

(deftest reasoning-names-no-package-s-word
  (is (= ["fukan.fabric.calculus" "fukan.fabric.liveness"] reasoning))
  (doseq [n reasoning]
    (is (= #{} (package-words (slurp (io/resource (str (str/replace (str/replace n "." "/") "-" "_") ".clj"))))) n))
  (testing "each way of naming one is seen"
    (doseq [[said code] {":fukan.common.extraction.clojure.operation/Fn" "(q '[(is ?f :fukan.common.extraction.clojure.operation/Fn)])"
                         ":val/private"  "(q '[[?f :val/private true]])"
                         "(calls …)"     "(q '[(calls+ ?f ?g)])"
                         "\"uses\""      "(q '[[?r :rel/kind \"uses\"]])"}]
      (is (= #{said} (package-words code)) code))
    (is (= #{"(performs …)"} (package-words "(defrelation :r \"d\" [?x] [(performs ?x ?y)])")))))

(deftest a-reading-needs-no-package
  (testing "the fabric and a type dialect, in a JVM of their own"
    (let [ask '(do (require 'fukan.common.typing.malli 'fukan.fabric 'fukan.fabric.liveness 'fukan.fabric.model)
                   (assert (not (find-ns 'fukan.common.extraction.clojure.operation)))
                   (let [facts (doto (java.io.File/createTempFile "alone" ".edn")
                                 (spit (pr-str [{:sort :fukan.common.vocab.grouping/Grouping :id "goal"}
                                                {:sort :fukan.fabric.level/Level :id "intent" :slots {:member ["goal"]}}
                                                {:sort :fukan.fabric.claim/Claim :id "held" :doc "It holds."
                                                 :slots {:owner "goal" :reads ["goal"] :kind "guarantee" :source "judged"}}])))
                         db ((resolve 'fukan.fabric.model/build) {:spec-dirs ["no-such-spec-dir"] :ledger [] :facts {"design" [(str facts)]}})
                         r  ((resolve 'fukan.fabric.liveness/report) db {:code? true :changed ["goal"]})]
                     (.delete facts)
                     (prn (mapv (juxt :node :status) (:nodes r)) (mapv :claim (:claims (:at-stake r))) (filterv :undecided (:laws r))))
                   (shutdown-agents))
          {:keys [exit out err]} (shell/sh "java" "-Dclj-reload.auto-init=false" "-cp" (System/getProperty "java.class.path")
                                           "clojure.main" "-e" (pr-str ask))]
      (is (zero? exit) err)
      (is (= "[[\"held\" :due]] [\"held\"] []" (last (str/split-lines out)))))))
