(ns fukan.canvas.core.declared-test
  "A structure is held as the Lexicon shape it declares, and read back from it."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.java.shell :as shell]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [fukan.canvas.core.structure :as s :refer [defrelation defstructure]]
            [fukan.common]
            [lexicon.core :as lexicon]))

(defstructure Holding
  "What a library holds."
  {:label :string
   :about [:? Any]})

(defstructure Shelf "Where it stands.")

(defstructure Volume
  "One bound copy."
  {:on    [:+ {:form true} Shelf Holding]
   :state [:? [:enum "in" "out"]]}
  (sub Holding)
  (law "a volume is labelled" {:key :declared-test/unlabelled :offenders [?v] :where [(not [?v :val/label _])]}))

(deftest a-sort-is-held-as-its-shape
  (is (= '[:map {:lexicon/name       :fukan.canvas.core.declared-test.Volume
                 :lexicon/doc        "One bound copy."
                 :lexicon/sub        :fukan.canvas.core.declared-test.Holding
                 :lexicon/invariants [{:name      :declared-test/unlabelled
                                       :doc       "a volume is labelled"
                                       :violation [(not [?v :val/label _])]
                                       :offenders [?v]}]}
           [:fukan.canvas.core.declared-test.Volume/on
            {:form true :lexicon/ref [:fukan.canvas.core.declared-test.Shelf :fukan.canvas.core.declared-test.Holding]}
            [:sequential {:min 1} :string]]
           [:fukan.canvas.core.declared-test.Volume/state {:optional true} [:enum "in" "out"]]]
         (s/declaration-of ::Volume)))
  (testing "its genus by name, and the slots it has from it read of the genus"
    (is (= [:label :about :on :state] (mapv :rel (:slots (s/structure-by-tag ::Volume)))))
    (is (= [:on :state] (mapv :rel (s/authored-slots (s/structure-by-tag ::Volume)))))))

(defn- refusal [form]
  (binding [*ns* (the-ns 'fukan.canvas.core.declared-test)]
    (try (eval form) nil
         (catch Throwable t (str/join "\n" (map ex-message (take-while some? (iterate ex-cause t))))))))

(defrelation :declared-near "Test: one beside another; left open.")
(defrelation :declared-reaches "Test: one after another."
  (:sub :declared-near)
  [?a ?b] [(on ?a ?b)] [(on ?a ?m) (declared-reaches ?m ?b)])
(defrelation :declared-held "Test: how many a shelf holds." [?s (count ?v)] [(on ?v ?s)])
(defrelation :declared-either "Test: defined by an expression." (:eq [:alt :on :about]))

(deftest a-relation-is-held-as-its-query
  (testing "an open one says its name alone; one that feeds it, that it is :sub of it"
    (is (= '{:name declared-near :doc "Test: one beside another; left open." :fukan/ns "fukan.canvas.core.declared-test"}
           (s/declaration-of :declared-near)))
    (is (= '{:name  declared-reaches :doc "Test: one after another." :fukan/ns "fukan.canvas.core.declared-test"
             :sub   declared-near :params [?a ?b]
             :cases [{:where [(on ?a ?b)]} {:where [(on ?a ?m) (declared-reaches ?m ?b)]}]}
           (s/declaration-of :declared-reaches))))
  (testing "a head that aggregates and an expression over relations are fukan's, in its own keys"
    (is (= '{:params [?s ?v] :where [(on ?v ?s)] :fukan/aggregates {1 count}}
           (select-keys (s/declaration-of :declared-held) [:params :where :fukan/aggregates])))
    (is (= '[?s (count ?v)] (:head (:derived-rule (s/structure-by-tag :declared-held)))))
    (is (= {:incl :eq :expr [:alt :on :about]} (:fukan/inclusion (s/declaration-of :declared-either)))))
  (testing "every registered declaration is plain data Lexicon reads"
    (doseq [{:keys [tag]} (s/all-structures) :let [d (s/declaration-of tag)]]
      (is (if (map? d) (lexicon/query d) (lexicon/describe-shape d)) (str tag)))))

(deftest a-derived-relation-has-a-body
  (is (re-find #"declared-hollow: a derived relation has a body"
               (str (refusal '(fukan.canvas.core.structure/defrelation :declared-hollow "d" [?a ?b]))))))

(deftest the-shapes-of-the-shipped-vocabularies-are-one-lexicon-vocabulary
  (let [shapes (for [{:keys [tag]} (s/all-structures)
                     :when (some-> (namespace tag) (str/starts-with? "fukan.common"))]
                 (s/declaration-of tag))
        ;; what they refer to outside fukan.common is the kernel's own
        shapes (vec (distinct (concat shapes (keep #(s/declaration-of (:tag %))
                                                   (filter #(some-> (:tag %) namespace (str/starts-with? "fukan.canvas.core.reflect")
                                                                    (and (not (str/includes? (namespace (:tag %)) "-test"))))
                                                           (s/all-structures))))))]
    (is (< 40 (count shapes)))
    (is (lexicon/vocabulary shapes) "every shape one names is there")
    (is (= shapes (edn/read-string (pr-str shapes))) "and they are plain data")))

(deftest a-sort-name-with-a-dot-is-refused
  (testing "a shape's name is read back by its last dot, so one in a sort's own name would name another"
    (is (re-find #"declared-test/Two\.Words cannot be declared: .* no dot"
                 (str (refusal '(fukan.canvas.core.structure/defstructure Two.Words "d" {:a :string})))))
    (is (nil? (s/structure-by-tag (keyword "fukan.canvas.core.declared-test" "Two.Words"))))))

(deftest a-reader-is-named
  (is (re-find #"\(reader …\) names a function"
               (str (refusal '(fukan.canvas.core.structure/defstructure ^:value Placed "d" {:a :string} (reader (fn [x] x))))))))

(deftest an-older-lexicon-is-refused-by-name
  (testing "a consumer's own older pin of Lexicon wins over fukan's: loading says so, and what to add"
    (let [old  (doto (io/file (System/getProperty "java.io.tmpdir") (str "fukan-old-lexicon-" (System/nanoTime)))
                 (-> (io/file "lexicon") .mkdirs))
          core (io/file old "lexicon" "core.clj")]
      (try
        (spit core "(ns lexicon.core)\n(defn vocabulary [_] nil)\n")
        (let [{:keys [exit out err]}
              (shell/sh "java" "-cp" (str old java.io.File/pathSeparator (System/getProperty "java.class.path"))
                        "clojure.main" "-e" "(require 'fukan.canvas.core.structure)")
              said (str out err)]
          (is (not (zero? exit)))
          (is (str/includes? said "is older than this fukan needs: it has no"))
          (is (str/includes? said (str core)) "naming the one found")
          (is (re-find #"add beside it:  io\.github\.YabMas/lexicon \{:local/root \"/.*/lexicon\"\}" said)))
        (finally (io/delete-file core true)
                 (io/delete-file (io/file old "lexicon") true)
                 (io/delete-file old true))))))
