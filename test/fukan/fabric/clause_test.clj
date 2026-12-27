(ns fukan.fabric.clause-test
  "Clauses on elements (doc/STACK.md §4, §9 step 4): a statement declared inside the form of the
   element that owns it. Nesting is NOTATION — the clause elaborates to exactly the facts the same
   statement written at top level with its `:owner` (and default `:reads`) stated does, and owning it
   changes nothing about the element. Only the clause's id, which names the namespace it is written
   in, says where it was written.

   Also here, the other half of the step: a docstring is presentation (§10). A record traced at a
   node's digest WITH its docstring — what every digest was before docstrings left them — is as
   current as one traced at the node's own digest, until the node's content (or its docstring)
   moves."
  (:require [clojure.data :as data]
            [clojure.test :refer [deftest is testing]]
            [clojure.walk :as walk]
            [fukan.cozo.build :as build]
            [fukan.cozo.query :as cq]
            [fukan.fabric.admission-model :as am]
            [fukan.fabric.ledger :as ledger]
            [fukan.fabric.liveness :as liveness]
            [fukan.fabric.model :as model]
            [fukan.fabric.support :as f]))

;; ── the admission model, with its clauses written in their owners' forms ─────

(def ^:private statement-heads '#{Claim Guarantee Rely Assumption Requirement})

(defn- opts-of [form] (some #(when (map? %) %) form))

(defn- nested-forms
  "`am/forms` with every statement whose owner is a Grouping of the model written inside that
   Grouping's form instead: its `:owner` dropped, and its `:reads` too where it reads its owner
   alone. The Groupings are declared first, so a clause may read one written after its owner."
  []
  (let [groupings (into #{} (keep #(when (= 'Grouping (first %)) (second %))) am/forms)
        owned     (group-by #(:owner (opts-of %))
                            (filter #(and (statement-heads (first %)) (groupings (:owner (opts-of %))))
                                    am/forms))
        bare      (fn [form]
                    (let [o (opts-of form)
                          o (cond-> (dissoc o :owner) (= [(:owner o)] (:reads o)) (dissoc :reads))]
                      (map #(if (map? %) o %) form)))]
    (into [(cons 'declare groupings)]
          (keep (fn [form]
                  (cond
                    (and (statement-heads (first form)) (groupings (:owner (opts-of form)))) nil
                    (= 'Grouping (first form)) (concat form (map bare (owned (second form))))
                    :else form)))
          am/forms)))

(def ^:private flat 'fukan.fabric.clause-test.flat)
(def ^:private nested 'fukan.fabric.clause-test.nested)

(defn- model-in
  "The model `forms` evaluated into `ns-sym`, built with its good ledger."
  [ns-sym forms]
  (let [nss (am/model! ns-sym [] (into {} (map (fn [f] [(second f) []])) am/forms))]
    (binding [*ns* (the-ns ns-sym)] (doseq [f forms] (eval f)))
    (let [db0 (f/build nss [])]
      (f/build nss (am/ledger ns-sym db0)))))

(defonce ^:private models
  (delay {:flat   (model-in flat am/forms)
          :nested (model-in nested (nested-forms))}))

(defn- facts
  "Every node the model in `ns-sym` authored, as `[name sort scalars doc #{[relation target-name]}]`:
   what it is, with every id read as the name it carries, so two models in two namespaces compare."
  [db ns-sym]
  (let [nodes (for [[e n s i] (cq/q '[:find ?e ?n ?s ?i :in $ :where [?e :entity/name ?n] [?e :structure/of ?s]
                                      [?e :entity/id ?i] (not [?e :val/plane _])]
                                    db)
                    :when (.startsWith ^String i (str ns-sym "/"))]
                [e n s])
        names (into {} (map (fn [[e n]] [e n])) nodes)
        rels  (cq/q '[:find ?from ?k ?to :in $ :where [?r :rel/from ?from] [?r :rel/kind ?k] [?r :rel/to ?to]] db)
        out   (reduce (fn [m [from k to]] (update m from (fnil conj #{}) [k (get names to :a-value)])) {} rels)]
    (set (for [[e n s] nodes
               :let [ent (cq/entity db e)]]
           [n s (into (sorted-map) (filter (fn [[k _]] (= "val" (namespace k)))) ent)
            (:entity/doc ent) (get out e #{})]))))

(deftest a-nested-clause-is-the-free-standing-one
  (let [{:keys [flat nested]} @models]
    (testing "the two models hold the same nodes, scalars, docstrings and relations, read by name"
      (let [[only-flat only-nested] (data/diff (facts flat 'fukan.fabric.clause-test.flat)
                                               (facts nested 'fukan.fabric.clause-test.nested))]
        (is (= [nil nil] [only-flat only-nested])))
      (is (< 30 (count (facts flat 'fukan.fabric.clause-test.flat)))))
    (testing "and every node's digest is the same, an element's included: owning a clause adds no
              relation from the element"
      (let [digests (fn [db ns-sym]
                      (into {} (for [[i d] (cq/q '[:find ?i ?d :in $ :where [?n :entity/id ?i]
                                                   [?n :digest/self ?d] [?n :entity/name _]
                                                   (not [?n :val/plane _])] db)
                                     :when (.startsWith ^String i (str ns-sym "/"))]
                                 [(subs i (inc (count (str ns-sym)))) d])))]
        ;; a node's digest counts its relations' targets by ID, and the ids name the namespace, so
        ;; only nodes relating nothing compare directly; the rest compare through `facts` above
        (is (= (select-keys (digests flat 'fukan.fabric.clause-test.flat) ["HeavyStart" "Host" "Person" "gate" "core"])
               (select-keys (digests nested 'fukan.fabric.clause-test.nested) ["HeavyStart" "Host" "Person" "gate" "core"])))))
    (testing "the fabric reads them the same"
      (let [statuses (fn [db ns-sym]
                       (into {} (for [n (:nodes (liveness/report db {:code? false}))
                                      :let [i (str (:node n))]
                                      :when (.startsWith i (str ns-sym "/"))]
                                  ;; an obligation's id names its claim's namespace too
                                  [(.replace (subs i (inc (count (str ns-sym)))) (str ns-sym "/") "")
                                   (:status n)])))]
        (is (= (statuses flat 'fukan.fabric.clause-test.flat)
               (statuses nested 'fukan.fabric.clause-test.nested)))))))

;; ── nesting in a module, an operation, a kind and a role ─────────────────────

(defn- eval-in!
  "Evaluate `forms` into a fresh namespace `ns-sym` that refers the code vocabulary and the fabric."
  [ns-sym forms]
  (remove-ns ns-sym)
  (binding [*ns* (create-ns ns-sym)]
    (refer-clojure)
    (require '[fukan.common.vocab.code.module :refer [Module]]
             '[fukan.common.vocab.code.operation :refer [Operation]]
             '[fukan.common.vocab.code.kind :refer [Kind]]
             '[fukan.common.vocab.role :refer [Role]]
             '[fukan.common.vocab.grouping :refer [Grouping]]
             '[fukan.fabric.claim :refer [Claim Guarantee Rely]]
             '[fukan.fabric.generic :refer [Generic]]
             '[fukan.fabric.justification :refer [Justification]]
             '[fukan.fabric.level :refer [Level]]
             '[fukan.common.typing.malli])
    (doseq [f forms] (eval f)))
  [ns-sym])

(def ^:private code-forms
  '[(Kind Ticket "A ticket." [:map [:id :string]]
      (Guarantee ticket-is-a-value "A ticket is a value." {:source "judged"}))
    (Module desk "The desk." {:child [Ticket]}
      (Operation issue! "Issue a ticket." {:signature [:=> [:catn [:who :string]] Ticket]}
        (Guarantee issue-is-unique "Every ticket issued is unique." {:source "judged"}))
      (Operation void! "Void a ticket." {:signature [:=> [:catn [:t Ticket]] :boolean]})
      (Guarantee desk-serves-in-order "Tickets are served in the order they were issued."
        {:reads [issue! void!] :source "judged"}))
    (Role counter-staff "Who works the desk." {:plays [issue! void!]}
      (Generic staff-log "Every counter action is logged." {:kind "guarantee" :source "judged"
                                                            :select [(plays ?r ?n) [?r :entity/name "counter-staff"]]}))
    (Level design "The design." {:member [desk counter-staff]})])

(defn- rels-of
  "`#{[kind target-name]}` the node named `nm` relates out."
  [db nm]
  (set (cq/q '[:find ?k ?tn :in $ ?nm :where [?e :entity/name ?nm] [?r :rel/from ?e] [?r :rel/kind ?k]
               [?r :rel/to ?t] [?t :entity/name ?tn]]
             db nm)))

(deftest a-clause-is-owned-by-the-form-it-is-written-in
  (let [db (build/model->cozo (eval-in! 'fukan.fabric.clause-test.code code-forms) {:roots []})]
    (testing "an operation's clause: owned by the operation, reading it, since it states no reads"
      (is (= #{["owner" "issue!"] ["reads" "issue!"]} (rels-of db "issue-is-unique"))))
    (testing "a module's clause: owned by the module, reading what it states, which replaces the default"
      (is (= #{["owner" "desk"] ["reads" "issue!"] ["reads" "void!"]} (rels-of db "desk-serves-in-order"))))
    (testing "a kind's clause"
      (is (= #{["owner" "Ticket"] ["reads" "Ticket"]} (rels-of db "ticket-is-a-value"))))
    (testing "a role's generic: held by the role"
      (is (contains? (rels-of db "staff-log") ["owner" "counter-staff"])))
    (testing "the element holds none of them: owning a clause changes no structure"
      (is (= #{["child" "issue!"] ["child" "void!"] ["child" "Ticket"]}
             (set (filter #(= "child" (first %)) (rels-of db "desk")))))
      (is (empty? (filter #(#{"issue-is-unique" "ticket-is-a-value"} (second %))
                          (concat (rels-of db "issue!") (rels-of db "Ticket"))))))))

(deftest a-clause-states-no-owner-of-its-own
  (let [e (try (eval-in! 'fukan.fabric.clause-test.twice
                         '[(Module m "M." {}
                             (Guarantee g "G." {:owner m :source "judged"}))])
               nil
               (catch Exception e e))]
    (is (re-find #"may not also write :owner" (str (ex-message (or (ex-cause e) e)))))))

;; ── a docstring is presentation: a record traced at the digest with it stays current ──

(def ^:private doc-forms
  '[(Grouping place "A place." {})
    (Level here "Here." {:member [place]})
    (Guarantee stands "The place stands." {:owner place :reads [place] :source "judged"})])

(defn- with-doc-digest [db i]
  (ffirst (cq/q '[:find ?d :in $ ?i :where [?n :entity/id ?i] [?n :digest/with-doc ?d]] db i)))

(deftest a-record-traced-with-the-docstring-is-current
  (let [ns-sym 'fukan.fabric.clause-test.doc
        nss    (eval-in! ns-sym doc-forms)
        i      #(str ns-sym "/" %)
        db0    (f/build nss [])
        ;; traced as a record was before docstrings left digests: the element at its digest WITH
        ;; its docstring (the claim's own digest counts its docstring either way)
        old    {:id "e-old" :subject (i "stands") :aspect :truth :verdict :holds :by "test" :at (f/at 1)
                :trace [[(i "stands") (f/digest db0 (i "stands"))] [(i "place") (with-doc-digest db0 (i "place"))]]}
        acc    {:id "a-old" :of (i "place") :read (with-doc-digest db0 (i "place")) :by "test" :at (f/at 1)}]
    (is (some? (with-doc-digest db0 (i "place"))))
    (is (not= (with-doc-digest db0 (i "place")) (f/digest db0 (i "place"))))
    (testing "it holds, and the acceptance stands"
      (let [db (f/build nss [old acc])]
        (is (contains? (f/names db :holds) "stands"))
        (is (contains? (f/names db :accepted) "place"))))
    (testing "rewording the element's docstring stales the record traced with it — but not one traced
              at the element's own digest, which never counted its docstring"
      (let [fresh (assoc old :id "e-new" :trace [[(i "stands") (f/digest db0 (i "stands"))]
                                                 [(i "place") (f/digest db0 (i "place"))]])]
        (eval-in! ns-sym (walk/postwalk-replace {"A place." "A place, reworded."} doc-forms))
        (let [db (f/build nss [old])]
          (is (not (contains? (f/names db :holds) "stands"))))
        (let [db (f/build nss [fresh])]
          (is (contains? (f/names db :holds) "stands")))))))

;; ── a clause that moved keeps what was judged of it ──────────────────────────

(def ^:private home 'fukan.fabric.clause-test.home)
(def ^:private away 'fukan.fabric.clause-test.away)

(def ^:private element-alone
  '[(Grouping place "A place." {})
    (Level here "Here." {:member [place]})])

(def ^:private claim-away
  '[(refer 'fukan.fabric.clause-test.home :only '[place])
    (Guarantee stands "The place stands." {:owner place :reads [place] :source "judged"})])

(def ^:private argument-away
  '[(refer 'fukan.fabric.clause-test.home :only '[place])
    (refer 'fukan.fabric.clause-test.away :only '[stands])
    (Guarantee still "The place is still." {:owner place :reads [place] :source "judged"})
    (Justification stands-so-still "It stands, so it is still."
      {:owner place :target still :premises [stands] :form "composition"})])

(def ^:private claim-at-home
  '[(Grouping place "A place." {}
      (Guarantee stands "The place stands." {:source "judged"}))
    (Level here "Here." {:member [place]})])

(def ^:private argument-after
  '[(refer 'fukan.fabric.clause-test.home :only '[place stands])
    (Guarantee still "The place is still." {:owner place :reads [place] :source "judged"})
    (Justification stands-so-still "It stands, so it is still."
      {:owner place :target still :premises [stands] :form "composition"})])

(deftest a-moved-clause-carries-its-records
  (let [db0     (f/build (into (eval-in! home element-alone) (eval-in! away claim-away)) [])
        was     (str away "/stands")
        is-now  (str home "/stands")
        ev      (f/evidence db0 "e-stands" was :holds 1
                            :trace [[(str home "/place") (f/digest db0 (str home "/place"))]])
        acc     {:id "a-stands" :of was :read (f/digest db0 was) :by "person" :at (f/at 1)}
        other   {:id "e-other" :subject "elsewhere/x" :aspect :truth :verdict :holds :by "test" :at (f/at 1)
                 :trace [["elsewhere/x" "d"]]}
        renames {was is-now}
        copies  (ledger/carried [ev acc other] renames)]
    (testing "a copy of each record naming what moved, and only those"
      (is (= #{"e-stands" "a-stands"} (set (map #(first (.split ^String (:id %) "~")) copies)))
          "each copy's id names the record it copies"))
    (testing "the copy is the record — same verdict, digests, :by and :at — naming the new ids"
      (let [c (first (filter :subject copies))]
        (is (= (assoc ev :id (:id c) :subject is-now
                      :trace (mapv (fn [[i d]] [(get renames i i) d]) (:trace ev)))
               c))))
    (testing "carrying twice gives the same copies"
      (is (= copies (ledger/carried [ev acc other] renames))))
    (testing "written into its owner's form, the clause is what it was, so the copies are current"
      (remove-ns away)
      (let [db (f/build (eval-in! home claim-at-home) copies)]
        (is (contains? (f/names db :holds) "stands"))
        (is (contains? (f/names db :accepted) "stands"))))))

(deftest an-argument-resting-on-a-moved-clause-keeps-its-verdict
  ;; the argument names the clause by id, so its digest moves with the clause's id — its content
  ;; otherwise the same. Carried with what it was before, its verdict stays current.
  (let [arg     'fukan.fabric.clause-test.argument
        nss0    (into (eval-in! home element-alone) (eval-in! away claim-away))
        nss0    (into nss0 (eval-in! arg argument-away))
        db0     (f/build nss0 [])
        was     (str away "/stands")
        is-now  (str home "/stands")
        j       (str arg "/stands-so-still")
        ev      (f/evidence db0 "e-arg" j :holds 1
                            :trace [[was (f/digest db0 was)] [(str arg "/still") (f/digest db0 (str arg "/still"))]])
        renames {was is-now}]
    (remove-ns away)
    (let [nss   (into (eval-in! home claim-at-home) (eval-in! arg argument-after))
          moved (model/moved-digests {:nss nss} renames)
          db    (f/build nss (ledger/carried [ev] renames moved))]
      (is (= #{j} (set (keys moved))) "only the argument relates to what moved")
      (testing "carried with its digest before and now, the argument's verdict is current"
        (is (contains? (f/names db :holds) "stands-so-still")))
      (testing "without it, the argument's own digest moved and its verdict is stale"
        (let [db (f/build nss (ledger/carried [ev] renames))]
          (is (not (contains? (f/names db :holds) "stands-so-still"))))))))

(deftest the-reading-names-the-digest-with-the-docstring
  ;; a harness comparing a record's trace with the reading itself, rather than through the
  ;; calculus, must accept what the calculus accepts
  (let [ns-sym 'fukan.fabric.clause-test.reading
        nss    (eval-in! ns-sym doc-forms)
        i      #(str ns-sym "/" %)
        db     (f/build nss [])
        r      (liveness/report db {:code? false})]
    (is (= (with-doc-digest db (i "place")) (get-in r [:digests-with-doc (i "place")]))
        "an element with a docstring: its digest with it")
    (is (not= (get-in r [:digests (i "place")]) (get-in r [:digests-with-doc (i "place")])))
    (is (not (contains? (:digests-with-doc r) (i "stands")))
        "a statement's own digest counts its docstring already: nothing beside it")
    (is (every? (set (keys (:digests r))) (keys (:digests-with-doc r)))
        "only nodes the reading names a digest for")))
