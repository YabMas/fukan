(ns fukan.fabric.role-pass-test
  "The role pass: a role whose players are DESCRIBED (`:derive`) over the design and the code, so a
   generic selecting through it is stated of whatever the description finds — namespaces under a
   prefix, namespaces whose code reaches another — with no element invented to name them. A found
   player is recorded as a node of its own, so the set moving moves neither the role's digest nor a
   surviving instance's; a description that reads what the fabric makes is refused."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [fukan.canvas.core.structure :as structure :refer [defstructure]]
            [fukan.common.vocab.role]
            [fukan.cozo.db :as db]
            [fukan.cozo.law :as law]
            [fukan.cozo.query :as cq]
            [fukan.fabric.generic]
            [fukan.fabric.liveness :as liveness]
            [fukan.fabric.model :as model]
            [fukan.model.extraction :as extraction]
            [fukan.infra.model]))

(defn- with-species
  "Run `t` with a species of role and one of generic registered, and leave the registry without them:
   a genus with species emits another rule, which every later test would see."
  [t]
  (let [registry @#'structure/structures, was @registry]
    (try (defstructure Reachers "A project's own species of role." (sub :fukan.common.vocab.role/Role))
         (defstructure ^:statement Rule "A project's own species of generic." (sub :fukan.fabric.generic/Generic))
         (t)
         (finally (reset! registry was)
                  (swap! @#'structure/generation inc)))))

(use-fixtures :once
  (fn [t]
    (let [was @@#'extraction/fact-extractor]
      (extraction/register-fact-extractor! @#'fukan.infra.model/extract-project-facts)
      (try (t) (finally (extraction/register-fact-extractor! was))))))

(defn- tmp [prefix] (io/file (System/getProperty "java.io.tmpdir") (str prefix (System/nanoTime))))

(defn- src-tree
  "A source root holding each `[ns-name text]` of `files`."
  [files]
  (let [root (doto (tmp "role-pass-src-") (.mkdirs))]
    (doseq [[n text] files
            :let [f (io/file root (str (str/replace (str/replace n "." "/") "-" "_") ".clj"))]]
      (.mkdirs (.getParentFile f))
      (spit f text))
    (str root)))

(def ^:private code
  {"sim.db"        "(ns sim.db \"The store.\")\n(defn query \"Ask it.\" [] 1)\n"
   "sim.door"      "(ns sim.door \"The door.\" (:require [sim.db]))\n(defn read-it \"Through the door.\" [] (sim.db/query))\n"
   "sim.cmd.alpha" "(ns sim.cmd.alpha \"A command.\" (:require [sim.db]))\n(defn run \"Straight to the store.\" [] (sim.db/query))\n"
   "sim.cmd.beta"  "(ns sim.cmd.beta \"A command.\" (:require [sim.door]))\n(defn run \"Through the door.\" [] (sim.door/read-it))\n"
   "sim.cmd.gamma" "(ns sim.cmd.gamma \"A command.\")\n(defn run \"No store.\" [] 2)\n"
   "sim.other"     "(ns sim.other \"Elsewhere.\" (:require [sim.db]))\n(defn run \"Straight to the store.\" [] (sim.db/query))\n"})

(def ^:private reaches-db
  '[(is ?n :fukan.common.extraction.clojure.module/Ns) (contains ?n ?f) (calls+ ?f ?g)
    (contains ?d ?g) [?d :entity/name "sim.db"]])

(def ^:private under-cmd
  '[(is ?n :fukan.common.extraction.clojure.module/Ns) [?n :entity/name ?nm]
    [(clojure.string/starts-with? ?nm "sim.cmd.")]])

(defn- design
  "The held design: a holder, its generic stated of every player of `role`, and the roles."
  [roles]
  (into [{:sort :fukan.fabric.level/Level :id "lv-intent" :slots {:member ["goal"]}}
         {:sort :fukan.fabric.level/Level :id "lv-design" :slots {:above "lv-intent" :member ["holder"]}}
         {:sort :fukan.fabric.level/Level :id "lv-impl" :slots {:above "lv-design" :produced-on "code"}}
         {:sort :fukan.common.vocab.grouping/Grouping :id "goal"}
         {:sort :fukan.common.vocab.grouping/Grouping :id "holder"}
         {:sort :fukan.fabric.realizes/Realizes :id "serves" :slots {:lower "holder" :upper "goal"}}
         {:sort :fukan.fabric.generic/Generic :id "through-door" :doc "Its code reaches the store only through the door."
          :slots {:owner "holder" :kind "guarantee" :source "judged"
                  :select '[(plays ?r ?n) [?r :entity/id "reachers"]]}}]
        roles))

(defn- build
  "The reading's model of `roles` over the code `files`, with `records` on the ledger."
  ([roles files] (build roles files []))
  ([roles files records]
   (let [facts  (doto (tmp "role-pass-design-") (spit (pr-str (design roles))))
         ledger (doto (tmp "role-pass-ledger-") (spit (str/join "\n" (map pr-str records))))]
     (model/build {:spec-dirs ["no-such-spec-dir"] :src (src-tree files) :ledger [(str ledger)]
                      :facts {"design" [(str facts)]}}))))

(defn- instances [d]
  (set (map first (cq/q '[:find ?cn :in $ % :where (fabric-instance-of ?c ?g) [?c :entity/id ?cn]] d []))))

(defn- digest-of [d id]
  (ffirst (cq/q '[:find ?dg :in $ % ?i :where [?n :entity/id ?i] [?n :digest/self ?dg]] d [] id)))

(def ^:private reachers {:sort :fukan.common.vocab.role/Role :id "reachers" :doc "Namespaces whose code reaches the store, by any path."
                         :slots {:derive reaches-db}})

(deftest a-description-finds-the-players-a-generic-is-stated-of
  (let [d (build [reachers] code)]
    (try
      (testing "every namespace reaching the store by any path, the door's callers included — and no other"
        (is (= #{"through-door@sim.door" "through-door@sim.cmd.alpha" "through-door@sim.cmd.beta" "through-door@sim.other"}
               (instances d))))
      (testing "an instance is owned by the code node it is about"
        (is (= "sim.cmd.alpha"
               (ffirst (cq/q '[:find ?o :in $ % :where [?c :entity/id "through-door@sim.cmd.alpha"]
                               (fabric-claim-owner ?c ?u) [?u :entity/id ?o]] d [])))))
      (finally (db/close d)))))

(deftest a-species-of-role-and-of-generic-is-evaluated-as-its-genus-is
  (with-species
   (fn []
    (let [rule {:sort ::Rule :id "ruled" :doc "Its code asks the store nothing twice."
                :slots {:owner "holder" :kind "guarantee" :source "judged"
                        :select '[(plays ?r ?n) [?r :entity/id "reachers"]]}}
          d    (build [(assoc reachers :sort ::Reachers) rule] code)
          reached ["sim.door" "sim.cmd.alpha" "sim.cmd.beta" "sim.other"]]
      (try
        (is (= (set (for [g ["through-door" "ruled"], n reached] (str g "@" n))) (instances d)))
        (is (empty? (filter #(= "fukan.fabric" (some->> (:structure %) namespace (re-find #"^fukan\.fabric"))) (law/check d)))
            "the instances of a species satisfy the fabric's laws")
        (is (= [{:role "reachers" :players 4 :found 4}] (:roles (liveness/report d {:code? true}))))
        (finally (db/close d)))))))

(deftest a-structural-description-and-named-players-are-one-role
  (let [d (build [{:sort :fukan.common.vocab.role/Role :id "reachers" :slots {:derive under-cmd :plays ["holder"]}}] code)]
    (try
      (is (= #{"through-door@sim.cmd.alpha" "through-door@sim.cmd.beta" "through-door@sim.cmd.gamma" "through-door@holder"}
             (instances d))
          "the namespaces under the prefix, found, and the element named")
      (finally (db/close d)))))

(deftest the-player-set-moving-moves-no-digest-but-its-own
  (let [more (assoc code "sim.cmd.delta" "(ns sim.cmd.delta \"A command.\" (:require [sim.db]))\n(defn run \"Straight.\" [] (sim.db/query))\n")
        d1   (build [reachers] code)
        d2   (build [reachers] more)]
    (try
      (is (contains? (instances d2) "through-door@sim.cmd.delta") "a namespace that starts matching joins")
      (is (= (digest-of d1 "reachers") (digest-of d2 "reachers")) "the role's digest does not move")
      (is (= (digest-of d1 "through-door@sim.cmd.alpha") (digest-of d2 "through-door@sim.cmd.alpha"))
          "nor a surviving instance's")
      (finally (db/close d1) (db/close d2)))))

(deftest a-fixed-player-stays-when-its-description-is-stable
  (let [fixed (assoc code "sim.cmd.alpha" "(ns sim.cmd.alpha \"A command.\" (:require [sim.door]))\n(defn run \"Through the door now.\" [] (sim.door/read-it))\n")
        d     (build [reachers] fixed)]
    (try
      (is (contains? (instances d) "through-door@sim.cmd.alpha")
          "routed through the door, it still reaches the store: still a player")
      (finally (db/close d)))))

(deftest a-description-reading-what-the-fabric-makes-is-refused
  (testing "by name: a fabric relation"
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"describes its players through"
                          (build [{:sort :fukan.common.vocab.role/Role :id "reachers"
                                   :slots {:derive '[(fabric-due ?n)]}}] code))))
  (testing "by its answer: another role's found players, which only the whole model holds"
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"reads what a producer made after it"
                          (build [reachers
                                  {:sort :fukan.common.vocab.role/Role :id "echo"
                                   :slots {:derive '[(plays ?r ?n) [?r :entity/id "reachers"]]}}]
                                 code)))))

(deftest a-generic-reads-the-code-only-through-a-role
  (is (thrown-with-msg? clojure.lang.ExceptionInfo #"reads what a producer made"
                        (let [facts  (doto (tmp "role-pass-design-")
                                       (spit (pr-str (conj (design [])
                                                           {:sort :fukan.fabric.generic/Generic :id "direct" :doc "Its code is small."
                                                            :slots {:owner "holder" :kind "guarantee" :source "judged"
                                                                    :select reaches-db}}))))
                              ledger (doto (tmp "role-pass-ledger-") (spit ""))]
                          (model/build {:spec-dirs ["no-such-spec-dir"] :src (src-tree code) :ledger [(str ledger)]
                                           :facts {"design" [(str facts)]}})))
      "a selection naming the code itself chooses from the whole model what the design does not hold"))

(defn- verdict [id subject v t]
  {:id id :subject subject :aspect :truth :verdict v :by "test" :at (java.util.Date. (long t))
   :trace [[subject "d0"]]})

(defn- unbound
  "The `:unbound` rows of a reading of `files` over `records`, `opts` as `liveness/report` takes them."
  [files records opts]
  (let [d (build [reachers] files records)]
    (try (get-in (liveness/report d opts) [:flags :unbound]) (finally (db/close d)))))

(def ^:private with-zeta
  (assoc code "sim.cmd.zeta" "(ns sim.cmd.zeta \"A command.\")\n(defn run \"No store any more.\" [] 3)\n"))

(deftest an-instance-that-left-its-role-while-holding-is-unbound
  ;; `sim.cmd.zeta` was a player, judged holding, and is gone from the role: an unstable description
  (let [d (build [reachers] with-zeta
                 [(verdict "e1" "through-door@sim.cmd.zeta" :fails 1)
                  (verdict "e2" "through-door@sim.cmd.zeta" :holds 2)
                  (verdict "e3" "through-door@sim.cmd.eta" :holds 1)
                  (verdict "e4" "through-door@sim.cmd.eta" :fails 2)
                  (verdict "e5" "gone-generic@sim.cmd.alpha" :holds 1)])
        r (liveness/report d {:code? true})]
    (try
      (is (= [{:instance "through-door@sim.cmd.zeta" :generic "through-door" :held-at 2 :element :present}]
             (get-in r [:flags :unbound]))
          "only the one whose newest verdict held, of a generic the model still holds")
      (testing "every role with a description says how many players it has, and how many were found"
        (is (= [{:role "reachers" :players 4 :found 4}] (:roles r))))
      (finally (db/close d)))))

(deftest an-unbound-instance-says-when-its-element-is-not-in-the-model
  (let [held    (verdict "e1" "through-door@sim.cmd.zeta" :holds 1)
        element (fn [files opts] (mapv (juxt :instance :element) (unbound files [held] opts)))]
    (testing "deleted: the code read holds no such element"
      (is (= [["through-door@sim.cmd.zeta" :absent]] (element code {:code? true}))))
    (testing "read over part of the code, it is as absent — the row stays, and claims no more than that"
      (is (= [["through-door@sim.cmd.zeta" :absent]] (element (select-keys with-zeta ["sim.db" "sim.door"]) {:code? true}))))
    (testing "read without code, nothing is said of code that is not there"
      (is (= [["through-door@sim.cmd.zeta" :unread]] (element {} {:code? false}))))
    (testing "an element of the design is present whatever code is read"
      (is (= [["through-door@goal" :present]]
             (mapv (juxt :instance :element) (unbound {} [(verdict "e1" "through-door@goal" :holds 1)] {:code? false})))))
    (testing "renamed and out of its role at once: the old name is absent, and no row names the new one"
      (is (= [["through-door@sim.cmd.zeta" :absent]]
             (element (assoc code "sim.cmd.zed" "(ns sim.cmd.zed \"A command.\")\n(defn run \"No store any more.\" [] 3)\n")
                      {:code? true}))))))
