(ns fukan.fabric.admission-test
  "The statement types, refinement and decisions on their reference model
   (`fukan.fabric.admission-model`). Every expected status is written here by hand, from the
   model's own statements — never read back from the engine. A law test plants ONE break beside
   the good model and expects exactly its law to fire."
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.cozo.law :as law]
            [fukan.cozo.query :as cq]
            [fukan.fabric.admission-model :as am]
            [fukan.fabric.liveness :as liveness]
            [fukan.fabric.support :as f]))

(def ^:private good 'fukan.fabric.admission-test.good)

(defn- build
  "The model in `ns-sym` with `extra` forms beside it, and its ledger with `more` records (a
   function of the ledger-less db) beside the good one's."
  ([ns-sym] (build ns-sym [] (constantly [])))
  ([ns-sym extra more] (build ns-sym extra more {}))
  ([ns-sym extra more replaced]
   (let [nss (am/model! ns-sym extra replaced)
         db0 (f/build nss [])]
     (f/build nss (into (am/ledger ns-sym db0) (more db0))))))

(defonce ^:private model (delay (build good)))

(defn- db [] @model)

(defn- violations
  "`#{[law-key #{offender-name …}]}` of `db`."
  [db]
  (set (for [v (law/check db)]
         [(:key v) (set (for [row (:offenders v), e row] (:entity/name (cq/entity db e))))])))

(defn- planted
  "The laws `forms`, planted beside the good model in `ns-sym`, offend."
  [ns-sym forms]
  (violations (f/build (am/model! ns-sym forms) [])))

(deftest the-good-model-checks-clean
  (is (= #{} (violations (db)))))

(deftest statement-types
  (testing "each species reads as its type; a world assumption is an assumption, and so is a rely"
    (is (= #{"gate-reserves" "gate-fifo" "launcher-asks" "batch-asks" "admission-gated" "core-stamps"}
           (f/names (db) :guarantee)))
    (is (= #{"gate-sees-every-start" "gate-free-is-real" "gate-clock" "gate-classed"} (f/names (db) :rely)))
    (is (= #{"memavail-good" "starts-rare"} (f/names (db) :world-assumption)))
    (is (= #{"never-down" "begins-when-fits" "room-spares-work" "waiting-ordered" "no-bypass" "told-at-once"}
           (f/names (db) :requirement)))
    (is (= #{"gate-sees-every-start" "gate-free-is-real" "gate-clock" "gate-classed" "memavail-good" "starts-rare"}
           (f/names (db) :assumption)))))

(deftest met-and-due-per-type
  (testing "live: requirements that hold; a refinement's parts; world assumptions accepted at their
            digest; relies argued by composition, discharged by a neighbour, grounded, or only accepted"
    (is (= #{"begins-when-fits" "room-spares-work" "no-bypass" "memavail-good" "starts-rare" "gate-reserves"
             "gate-fifo" "launcher-asks" "batch-asks" "admission-gated" "gate-sees-every-start"
             "gate-free-is-real" "gate-clock" "core-stamps" "gate-classed"}
           (f/names (db) :live))))
  (testing "due: a requirement nothing holds; a refined requirement waiting on a part"
    (is (= #{"never-down" "waiting-ordered" "told-at-once"} (f/names (db) :due)))
    (is (= #{"waiting-ordered" "told-at-once"} (f/names (db) :rootcause)))
    (is (= #{"never-down"} (f/names (db) :waiting)))))

(deftest obligations-per-type
  (testing "the link passes the refined requirement's parts and the world assumption about what it
            realizes; a fulfilment resting on a world assumption meets one, evidence another"
    (is (= #{["r-gate" "begins-when-fits"] ["r-gate" "room-spares-work"] ["r-gate" "waiting-ordered"]
             ["r-gate" "starts-rare"] ["r-admission" "no-bypass"]}
           (f/pairs (db) :obligation)))
    (is (= #{["r-gate" "begins-when-fits"] ["r-gate" "room-spares-work"] ["r-admission" "no-bypass"]}
           (f/pairs (db) :live-ob))))
  (testing "an obligation from a world assumption is never met by acceptance: given above, made below"
    (is (contains? (f/pairs (db) :accepted-ob) ["r-gate" "starts-rare"]))
    (is (= #{["r-gate" "waiting-ordered"] ["r-gate" "starts-rare"]} (f/pairs (db) :due-ob)))))

(deftest a-broken-assumption
  (let [db (build 'fukan.fabric.admission-test.broken []
                  (fn [db0] [(f/evidence db0 "e-memavail" (am/id 'fukan.fabric.admission-test.broken "memavail-good")
                                         :fails 30)]))
        r  (liveness/report db {:code? false})
        row (fn [nm] (first (filter #(= (am/id 'fukan.fabric.admission-test.broken nm) (:node %)) (:nodes r))))]
    (testing "failing truth evidence on an accepted assumption breaks it: its watch tripped"
      (is (= #{"memavail-good"} (f/names db :broken)))
      (is (= {:status :due :species :assumption :root-cause true :why [{:because :broken}]}
             (select-keys (row "memavail-good") [:status :species :root-cause :why]))))
    (testing "what rests on it is due: the rely grounded in it, the obligation fulfilled from it"
      (is (= #{"never-down" "waiting-ordered" "told-at-once" "memavail-good" "gate-free-is-real"}
             (f/names db :due)))
      (is (contains? (f/pairs db :due-ob) ["r-gate" "begins-when-fits"])))
    (testing "the decision betting on it is to be revisited"
      (is (= #{["waiter-order" "memavail-good"]} (f/pairs db :decision-revisit)))
      (is (= ["fukan.fabric.admission-test.broken/memavail-good"]
             (:revisit (first (filter #(= "fukan.fabric.admission-test.broken/waiter-order" (:decision %))
                                      (:decisions r)))))))))

(deftest an-unaccepted-assumption
  (testing "with no acceptance, a world assumption is due as unaccepted, never failed"
    (let [nss (am/model! 'fukan.fabric.admission-test.unaccepted)
          r   (liveness/report (f/build nss []) {:code? false})
          row (first (filter #(= (am/id 'fukan.fabric.admission-test.unaccepted "memavail-good") (:node %))
                             (:nodes r)))]
      (is (= {:status :due :why [{:because :unaccepted}]} (select-keys row [:status :why]))))))

(deftest decisions
  (testing "both decisions stand; one is due, as the gate it introduced owns something due"
    (is (= #{"waiter-order" "gate-place"} (f/names (db) :standing)))
    (is (= #{"gate-place"} (f/names (db) :decision-due)))
    (is (empty? (f/pairs (db) :decision-revisit)))
    (is (empty? (f/names (db) :retired))))
  (testing "a decision that supersedes another retires what only the old one introduced"
    (let [ns 'fukan.fabric.admission-test.superseded
          db (f/build (am/model! ns '[(Guarantee gate-smallest "The gate admits the smallest waiting start first."
                                        {:owner gate :reads [gate] :source "judged"})
                                      (Decision waiter-order-2 "Smallest first, after all."
                                        {:question "In what order are waiting starts admitted?" :chosen "smallest first"
                                         :supersedes waiter-order :introduces [gate-smallest]})])
                      [])
          r  (liveness/report db {:code? false})]
      (is (= #{} (violations db)))
      (is (= #{"waiter-order"} (f/names db :superseded)))
      (is (= #{"gate-fifo"} (f/names db :retired)))
      (is (= [(am/id ns "gate-fifo")] (get-in r [:flags :retired])))
      (is (= :superseded (:status (first (filter #(= (am/id ns "waiter-order") (:decision %)) (:decisions r)))))))))

(deftest a-rely-discharged-by-its-neighbour
  (testing "a discharged rely is met by its argument, not acceptance, so it is no accepted-rely smell"
    (is (contains? (f/names (db) :justified) "gate-classed"))
    (is (not (contains? (f/names (db) :accepted-rely) "gate-classed")))
    (is (= #{"gate-clock"} (f/names (db) :accepted-rely))))
  (testing "the neighbour's guarantee serves: it is a premise, through the discharge, of the
            fulfilment the rely's owner owes"
    (is (not (contains? (f/names (db) :irrelevant) "core-stamps"))))
  (let [ns 'fukan.fabric.admission-test.neighbour-fails
        db (build ns [] (fn [db0] [(f/evidence db0 "e-stamps-fails" (am/id ns "core-stamps") :fails 30)]))]
    (testing "when the neighbour's guarantee fails, the rely, the obligation resting on it and the
              requirement it answers are due"
      (is (= #{"never-down" "waiting-ordered" "told-at-once" "core-stamps" "gate-classed"} (f/names db :due)))
      (is (contains? (f/pairs db :due-ob) ["r-gate" "begins-when-fits"]))
      (is (= #{"core-stamps" "waiting-ordered" "told-at-once"} (f/names db :rootcause))
          "the rely waits on the discharge's premise: its cause is the neighbour's")))
  (let [ns 'fukan.fabric.admission-test.accepted-only
        db (build ns '[(Rely gate-ordered "The core hands starts over in the order they came."
                         {:owner gate :reads [core] :source "judged"})
                       (Justification fulfil-ordered "First come, first served, with starts handed over in order, starves nothing."
                         {:owner gate :target (Obligation {:link r-gate :claim waiting-ordered})
                          :premises [gate-fifo gate-ordered] :form "fulfilment"})]
                  (fn [db0] (let [i (partial am/id ns)]
                              [(f/evidence db0 "e-ordered" (i "fulfil-ordered") :holds 10)
                               {:id "a-ordered" :of (i "gate-ordered") :read (f/digest db0 (i "gate-ordered"))
                                :by "test" :at (f/at 10)}])))]
    (testing "a fulfilment resting on a rely only accepted is met — and the rely is still flagged"
      (is (= #{} (violations db)))
      (is (contains? (f/pairs db :live-ob) ["r-gate" "waiting-ordered"]))
      (is (= #{"gate-clock" "gate-ordered"} (f/names db :accepted-rely)))))
  (let [ns 'fukan.fabric.admission-test.mutual
        db (build ns '[(Rely core-fits "Admission admits only the starts that fit."
                         {:owner core :reads [admission] :source "judged"})
                       (Justification discharge-fits "The gate, a part of admission, reserves memory."
                         {:owner core :target core-fits :premises [gate-reserves] :form "discharge"})]
                  (fn [db0] [(f/evidence db0 "e-discharge-fits" (am/id ns "discharge-fits") :holds 10)]))]
    (testing "two elements relying on each other, each discharged by the other's guarantee, is no
              circular reasoning: each guarantee stands on its own evidence, and both relies are met"
      (is (= #{} (violations db)))
      (is (every? (f/names db :live) ["core-fits" "gate-classed"]))))
  (let [ns 'fukan.fabric.admission-test.ring
        db (build ns '[(Rely ring-a "The core is ready." {:owner gate :reads [core] :source "judged"})
                       (Rely ring-b "The gate is ready." {:owner core :reads [gate] :source "judged"})
                       (Justification ring-ab "The gate is ready, so the core is."
                         {:owner gate :target ring-a :premises [ring-b] :form "discharge"})
                       (Justification ring-ba "The core is ready, so the gate is."
                         {:owner core :target ring-b :premises [ring-a] :form "discharge"})]
                  (fn [db0] [(f/evidence db0 "e-ab" (am/id ns "ring-ab") :holds 10)
                             (f/evidence db0 "e-ba" (am/id ns "ring-ba") :holds 10)]))]
    (testing "a discharge resting on a rely is refused, and support round a ring is named by L6"
      (is (= #{[:fabric/premise-not-guarantee #{"ring-ab" "ring-ba" "ring-a" "ring-b"}]
               [:fabric/support-cyclic #{"ring-a" "ring-b"}]}
             (violations db))))
    (testing "and the ring meets neither rely, though both arguments hold: met is a least fixpoint"
      (is (every? (f/names db :due) ["ring-a" "ring-b"]))
      (is (not-any? (f/names db :justified) ["ring-a" "ring-b"])))))

(def ^:private unlinked-core
  "The good model with the core linked to nothing: no `r-core`, so nothing wants the core — the
   gate's rely reads it all the same. The core composes `core-stamps` from its part's guarantee,
   and relies on an archive nothing wants either, discharged by the archive's guarantee."
  {:replaced '{r-core []
               core   [(Grouping stamper "The part of the core that classes a start.")
                       (Grouping archive "The archive of finished starts.")
                       (Grouping core "The core, which hands admission every heavy start." {:child [stamper]})]
               design [(Level design "How admission is built."
                         {:above intent :member [admission gate launcher batch-launcher core archive]})]}
   :extra '[(Guarantee stamper-classes "The stamper classes every start it is handed."
              {:owner stamper :reads [stamper] :source "judged"})
            (Justification compose-stamps "The stamper classes every start the core hands on, so the core stamps each."
              {:owner core :target core-stamps :premises [stamper-classes] :form "composition"})
            (Rely core-archived "Every finished start is archived."
              {:owner core :reads [archive] :source "judged"})
            (Guarantee archive-keeps "The archive keeps every start it is handed."
              {:owner archive :reads [archive] :source "judged"})
            (Justification discharge-archived "The archive keeps what it is handed, so every finished start is archived."
              {:owner core :target core-archived :premises [archive-keeps] :form "discharge"})]
   :ledger (fn [ns db0 & more]
             (let [i (partial am/id ns)]
               (into [(f/evidence db0 "e-stamper" (i "stamper-classes") :holds 10)
                      (f/evidence db0 "e-compose-stamps" (i "compose-stamps") :holds 10)
                      (f/evidence db0 "e-keeps" (i "archive-keeps") :holds 10)
                      (f/evidence db0 "e-discharge-archived" (i "discharge-archived") :holds 10)]
                     (for [[rid nm verdict] more] (f/evidence db0 rid (i nm) verdict 30)))))})

(defn- build-unlinked
  "The `unlinked-core` variant in `ns-sym`, with `more` `[record-id name verdict]` evidence, later
   than the rest."
  [ns-sym & more]
  (let [{:keys [replaced extra ledger]} unlinked-core]
    (build ns-sym extra #(apply ledger ns-sym % more) replaced)))

(defn- why-of
  "The `:status` and `:why` of the node `nm` in the reading of the model in `ns-sym` — `extra`
   forms beside it, `replaced` forms in place of the good ones — whose ledger is the good one with
   the records named in `dropped` left out and the `more` ones (a function of the ledger-less db)
   added."
  [ns-sym nm & {:keys [extra replaced dropped more]
                :or {extra [] replaced {} dropped #{} more (constantly [])}}]
  (let [nss (am/model! ns-sym extra replaced)
        db0 (f/build nss [])
        db  (f/build nss (into (vec (remove (comp (set dropped) :id) (am/ledger ns-sym db0))) (more db0)))
        r   (liveness/report db {:code? false})]
    (select-keys (first (filter #(= (am/id ns-sym nm) (:node %)) (:nodes r))) [:status :why])))

(deftest an-argument-not-met
  (testing "a rely its discharge argues for, the discharge unjudged, is due for the argument —
            to be judged, never accepted"
    (let [ns 'fukan.fabric.admission-test.discharge-unjudged]
      (is (= {:status :due :why [{:because :argument-not-met :justifications [(am/id ns "discharge-classed")]}]}
             (why-of ns "gate-classed" :dropped #{"e-discharge-classed"})))))
  (testing "and so it is when the discharge's own verdict fails"
    (let [ns 'fukan.fabric.admission-test.discharge-fails]
      (is (= {:status :due :why [{:because :argument-not-met :justifications [(am/id ns "discharge-classed")]}]}
             (why-of ns "gate-classed"
                     :more (fn [db0] [(f/evidence db0 "e-discharge-classed-fails" (am/id ns "discharge-classed")
                                                  :fails 30)]))))))
  (testing "a rely no justification targets, which no one accepted, is unaccepted"
    (is (= {:status :due :why [{:because :unaccepted}]}
           (why-of 'fukan.fabric.admission-test.discharge-none "gate-classed"
                   :replaced '{discharge-classed []} :dropped #{"e-discharge-classed"}))))
  (testing "the discharge judged to hold, its premise live, the rely is live"
    (is (= {:status :live} (why-of 'fukan.fabric.admission-test.discharge-holds "gate-classed"))))
  (testing "a guarantee with no valid evidence whose argument is unjudged says both"
    (let [ns 'fukan.fabric.admission-test.composition-unjudged
          {:keys [replaced extra ledger]} unlinked-core]
      (is (= {:status :due :why [{:because :no-valid-evidence}
                                 {:because :argument-not-met :justifications [(am/id ns "compose-stamps")]}]}
             (why-of ns "core-stamps" :extra extra :replaced replaced :dropped #{"e-stamps"}
                     :more (fn [db0] (remove (comp #{"e-compose-stamps"} :id) (ledger ns db0)))))))))

(deftest a-premise-of-a-wanted-argument-is-wanted
  (let [ns 'fukan.fabric.admission-test.unlinked
        db (build-unlinked ns)]
    (is (= #{} (violations db)))
    (testing "the core is wanted by nothing, and neither is what only it wants"
      (is (not-any? (f/names db :wanted) ["core" "stamper" "archive"])))
    (testing "the neighbour's guarantee is wanted as the premise of the discharge of a wanted rely —
              live, not moot, though nothing wants the core that owns it"
      (is (contains? (f/names db :wanted) "core-stamps"))
      (is (contains? (f/names db :live) "core-stamps"))
      (is (not (contains? (f/names db :moot) "core-stamps"))))
    (testing "transitively: the premise of the argument for that premise is wanted too"
      (is (contains? (f/names db :live) "stamper-classes"))
      (is (not (contains? (f/names db :moot) "stamper-classes"))))
    (testing "a premise of an argument whose target nothing wants stays moot: the core's own rely is
              moot, and so is the archive's guarantee that discharges it, though both are met"
      (is (= #{"core-archived" "archive-keeps"} (f/names db :moot)))
      (is (every? (f/names db :met) ["core-archived" "archive-keeps"]))))
  (let [ns 'fukan.fabric.admission-test.unlinked-fails
        db (build-unlinked ns ["e-stamps-fails" "core-stamps" :fails] ["e-stamper-fails" "stamper-classes" :fails])]
    (testing "so a failing premise is due where it was moot, and so is everything resting on it: the
              guarantee it composes, the rely that discharges, the obligation resting on the rely
              and the requirement it answers. The cause is the deepest premise's: the core's
              guarantee waits on its part's"
      (is (every? (f/names db :due) ["stamper-classes" "core-stamps" "gate-classed" "never-down"]))
      (is (= #{"stamper-classes" "waiting-ordered" "told-at-once"} (f/names db :rootcause)))
      (is (contains? (f/pairs db :due-ob) ["r-gate" "begins-when-fits"]))
      (is (not-any? (f/names db :moot) ["stamper-classes" "core-stamps"]))))
  (let [ns 'fukan.fabric.admission-test.unlinked-disputed
        db (build ns (:extra unlinked-core)
                  (fn [db0] (into ((:ledger unlinked-core) ns db0)
                                  [{:id "r-classed-demand" :aim (am/id ns "gate-classed") :against :demand
                                    :text "Nothing needs a start classed." :by "test" :at (f/at 20)}]))
                  (:replaced unlinked-core))]
    (testing "a rely disputed at demand is not wanted, so what discharges it is moot again"
      (is (not (contains? (f/names db :wanted) "gate-classed")))
      (is (every? (f/names db :moot) ["gate-classed" "core-stamps" "stamper-classes"]))))
  (let [ns 'fukan.fabric.admission-test.unlinked-unowned
        db (build ns (conj (:extra unlinked-core)
                           '(Guarantee core-hands-on "The core hands every start on." {:reads [core] :source "judged"})
                           '(Justification discharge-handed "The core hands every start on, so the gate sees it classed."
                              {:owner gate :target gate-classed :premises [core-hands-on] :form "discharge"}))
                  #((:ledger unlinked-core) ns %)
                  (:replaced unlinked-core))]
    (testing "a premise no one owns is unassigned, never wanted, though the argument it supports is"
      (is (contains? (f/names db :unassigned) "core-hands-on"))
      (is (not-any? #(contains? (f/names db %) "core-hands-on") [:wanted :due :moot])))))

(deftest laws-fire-on-their-planted-break
  (testing "a bare claim states its kind"
    (is (= #{[:fabric/claim-kindless #{"kindless"}]}
           (planted 'fukan.fabric.admission-test.kindless
                    '[(Claim kindless "A claim of no kind." {:owner gate :reads [gate] :source "judged"})]))))
  (testing "a typed claim's kind agrees with its type"
    (is (= #{[:fabric/species-kind-disagrees #{"mislabelled" "kinded-requirement"}]}
           (planted 'fukan.fabric.admission-test.mislabelled
                    '[(Guarantee mislabelled "A guarantee said to be an assumption."
                        {:owner gate :reads [gate] :source "judged" :kind "assumption"})
                      (Requirement kinded-requirement "A requirement said to be a guarantee."
                        {:owner gate :reads [gate] :source "judged" :kind "guarantee"
                         :characteristic "reliability" :fit "It does."})]))))
  (testing "a fulfilment rests on its owner's relies — never on another element's"
    (is (= #{} (planted 'fukan.fabric.admission-test.own-rely
                        '[(Justification fulfil-from-rely "Room is spared because the clock is monotonic."
                            {:owner gate :target (Obligation {:link r-gate :claim room-spares-work})
                             :premises [gate-clock] :form "fulfilment"})])))
    (is (= #{[:fabric/fulfilment-form #{"fulfil-from-foreign-rely"}]}
           (planted 'fukan.fabric.admission-test.foreign-rely
                    '[(Justification fulfil-from-foreign-rely "No start bypasses the gate, as its clock is monotonic."
                        {:owner admission :target (Obligation {:link r-admission :claim no-bypass})
                         :premises [gate-clock] :form "fulfilment"})]))))
  (testing "a fulfilment rests on no requirement"
    (is (= #{[:fabric/premise-not-guarantee #{"fulfil-from-requirement" "waiting-ordered"}]
             [:fabric/fulfilment-form #{"fulfil-from-requirement"}]}
           (planted 'fukan.fabric.admission-test.premise
                    '[(Justification fulfil-from-requirement "Room is spared because nothing starves."
                        {:owner gate :target (Obligation {:link r-gate :claim room-spares-work})
                         :premises [waiting-ordered] :form "fulfilment"})]))))
  (testing "a discharge argues a rely of its owner from guarantees of what the rely reads, or of a part
            of it — never from another element's, nor from its owner's own"
    (is (= #{} (planted 'fukan.fabric.admission-test.discharge-part
                        '[(Rely core-fits "Admission admits only the starts that fit."
                            {:owner core :reads [admission] :source "judged"})
                          (Justification discharge-fits "The gate, a part of admission, reserves memory."
                            {:owner core :target core-fits :premises [gate-reserves] :form "discharge"})])))
    (is (= #{[:fabric/discharge-form #{"discharge-stray" "discharge-own" "discharge-foreign" "discharge-bare"}]}
           (planted 'fukan.fabric.admission-test.discharge
                    '[(Justification discharge-stray "The launcher asks the gate, so every start is classed."
                        {:owner gate :target gate-classed :premises [launcher-asks] :form "discharge"})
                      (Justification discharge-own "The gate reserves memory, so every start is classed."
                        {:owner gate :target gate-classed :premises [gate-reserves] :form "discharge"})
                      (Justification discharge-foreign "Admission says the core stamps every start."
                        {:owner admission :target gate-classed :premises [core-stamps] :form "discharge"})
                      (Justification discharge-bare "Every start is classed, on nothing."
                        {:owner gate :target gate-classed :premises [] :form "discharge"})])))
    (is (= #{[:fabric/premise-not-guarantee #{"discharge-belief" "memavail-good"}]}
           (planted 'fukan.fabric.admission-test.discharge-belief
                    '[(Justification discharge-belief "Free memory is real, as MemAvailable is good."
                        {:owner gate :target gate-free-is-real :premises [memavail-good] :form "discharge"})]))))
  (testing "a grounding has a premise, and every premise is a world assumption"
    (is (= #{[:fabric/grounding-form #{"ground-bare" "ground-on-guarantee"}]}
           (planted 'fukan.fabric.admission-test.grounding
                    '[(Justification ground-bare "The clock is monotonic, on no ground."
                        {:owner gate :target gate-clock :premises [] :form "grounding"})
                      (Justification ground-on-guarantee "The clock is monotonic, as the gate reserves."
                        {:owner gate :target gate-clock :premises [gate-reserves] :form "grounding"})]))))
  (testing "a refinement argues a requirement of its owner from requirements"
    (is (= #{[:fabric/refinement-form #{"refine-guarantee" "refine-from-guarantee"}]}
           (planted 'fukan.fabric.admission-test.refinement
                    '[(Justification refine-guarantee "First come, first served, as nothing starves."
                        {:owner gate :target gate-fifo :premises [waiting-ordered] :form "refinement"})
                      (Justification refine-from-guarantee "The machine stays up, as the gate reserves."
                        {:owner HeavyStart :target never-down :premises [gate-reserves] :form "refinement"})]))))
  (testing "one standing decision per question"
    (is (= #{[:fabric/decision-question-twice #{"waiter-order" "waiter-rival"}]}
           (planted 'fukan.fabric.admission-test.rival
                    '[(Decision waiter-rival "Smallest first."
                        {:question "In what order are waiting starts admitted?" :chosen "smallest first"})]))))
  (testing "a decision supersedes only one on its own question"
    (is (= #{[:fabric/supersedes-foreign-question #{"moved" "waiter-order"}]}
           (planted 'fukan.fabric.admission-test.foreign
                    '[(Decision moved "The launcher decides."
                        {:question "Who decides admission?" :chosen "the launcher" :supersedes waiter-order})]))))
  (testing "supersession is acyclic"
    (is (= #{[:fabric/supersession-cyclic #{"turn-a" "turn-b"}]}
           (planted 'fukan.fabric.admission-test.cyclic
                    '[(declare turn-b)
                      (Decision turn-a "A." {:question "Whose turn is it?" :chosen "A" :supersedes turn-b})
                      (Decision turn-b "B." {:question "Whose turn is it?" :chosen "B" :supersedes turn-a})])))))

(deftest the-reading
  (let [r   (liveness/report (db) {:code? false})
        ns  (name good)
        row (fn [nm] (first (filter #(= (am/id good nm) (:node %)) (:nodes r))))]
    (testing "every claim row names its statement type"
      (is (= {"never-down" :requirement "gate-fifo" :guarantee "gate-clock" :rely "memavail-good" :assumption}
             (into {} (for [nm ["never-down" "gate-fifo" "gate-clock" "memavail-good"]]
                        [nm (:species (row nm))])))))
    (testing "the new flags"
      (is (= {:unallocated [(am/id good "told-at-once")]
              :accepted-relies [(am/id good "gate-clock")]
              :retired []
              :unfit-requirements [(am/id good "told-at-once")]}
             (select-keys (:flags r) [:unallocated :accepted-relies :retired :unfit-requirements]))))
    (testing "every decision, with its standing, whether it is due, and what to revisit"
      (is (= [{:decision (str ns "/gate-place") :question "Where is admission decided?"
               :status :standing :due true :revisit []}
              {:decision (str ns "/waiter-order") :question "In what order are waiting starts admitted?"
               :status :standing :due false :revisit []}]
             (:decisions r))))
    (testing "the text shows the decisions"
      (is (re-find #"decision \S+/gate-place: standing due" (liveness/text r))))
    (testing "due requirements count as due: the verb answers 1"
      (is (false? (liveness/quiet? r))))))

(deftest what-a-change-puts-at-stake
  (let [stake (fn [& nms] (liveness/at-stake (db) (mapv #(am/id good %) nms)))
        ids   (fn [& nms] (vec (sort (map #(am/id good %) nms))))
        claims (fn [r] (set (map :claim (:claims r))))
        served (fn [r] (set (map :claim (:served r))))]
    (testing "a change to one launcher: its own claim, the rely reading it and the composition reading
              admission are at stake — never the other launcher's claim"
      (let [r (stake "launcher")]
        (is (= (ids "launcher") (:touched r)))
        (is (= (set (ids "launcher-asks" "gate-sees-every-start" "admission-gated")) (claims r)))
        (is (= {:claim (am/id good "launcher-asks") :species :guarantee}
               (first (filter #(= (am/id good "launcher-asks") (:claim %)) (:claims r)))))
        (testing "the arguments resting on them, up to the obligation the fulfilment answers"
          (is (= (ids "compose-gated" "discharge-entry" "fulfil-no-bypass" "refine-never-down") (:arguments r)))
          (is (= [(str (am/id good "r-admission") "⊗" (am/id good "no-bypass"))] (:obligations r))))
        (testing "the requirement they serve, and the one it refines — none of the other requirements"
          (is (= (set (ids "no-bypass" "never-down")) (served r)))
          (is (every? #{:requirement} (map :species (:served r))))
          (is (not-any? (set (ids "begins-when-fits" "room-spares-work" "waiting-ordered" "told-at-once"))
                        (concat (claims r) (served r)))))
        (is (= [] (:decisions r)) "no decision introduced the launcher or what reads it")))
    (testing "the other launcher selects its own claim, not the first launcher's"
      (let [r (stake "batch-launcher")]
        (is (= (set (ids "batch-asks" "admission-gated")) (claims r)))
        (is (= (set (ids "no-bypass" "never-down")) (served r)))))
    (testing "a change to an element a decision introduced lists the decision; so does one to a claim
              another decision introduced"
      (let [r (stake "gate")]
        (is (= (ids "gate-place" "waiter-order") (:decisions r)))
        (is (= (set (ids "gate-reserves" "gate-fifo" "gate-sees-every-start" "gate-free-is-real" "gate-clock"
                         "gate-classed" "admission-gated"))
               (claims r))
            "the gate's own claims, and the claim reading admission, which holds the gate")
        (testing "the gate's obligations are at stake, and the requirements they pass down served"
          (is (= (conj (set (for [c ["begins-when-fits" "room-spares-work" "waiting-ordered" "starts-rare"]]
                              (str (am/id good "r-gate") "⊗" (am/id good c))))
                       ;; argued for from the claim reading admission
                       (str (am/id good "r-admission") "⊗" (am/id good "no-bypass")))
                 (set (:obligations r))))
          (is (= (set (ids "begins-when-fits" "room-spares-work" "waiting-ordered" "starts-rare" "no-bypass"
                           "never-down"))
                 (served r))))))
    (testing "a change to a neighbour reaches through the rely it discharges to the requirement the
              fulfilment resting on that rely answers, and the one that refines"
      (let [r (stake "core")]
        (is (= (set (ids "core-stamps" "gate-classed")) (claims r))
            "the neighbour's guarantee, and the rely reading the neighbour")
        (is (= (ids "discharge-classed" "fulfil-fits" "refine-never-down") (:arguments r)))
        (is (= [(str (am/id good "r-gate") "⊗" (am/id good "begins-when-fits"))] (:obligations r)))
        (is (= (set (ids "begins-when-fits" "never-down")) (served r)))))
    (testing "a change to the neighbour's guarantee alone — its rewording — reaches the rely only
              through the discharge"
      (let [r (stake "core-stamps")]
        (is (= (set (ids "core-stamps")) (claims r)))
        (is (= (ids "discharge-classed" "fulfil-fits" "refine-never-down") (:arguments r)))
        (is (= (set (ids "gate-classed" "begins-when-fits" "never-down")) (served r)))))
    (testing "an id the model holds nothing by is said, and puts nothing at stake"
      (let [r (stake "nowhere")]
        (is (= (ids "nowhere") (:unknown r)))
        (is (every? empty? (vals (select-keys r [:touched :claims :arguments :obligations :served :decisions]))))))
    (testing "the reading carries it when a change is asked about, and only then"
      (let [r (liveness/report (db) {:code? false :changed [(am/id good "launcher")]})]
        (is (= (stake "launcher") (:at-stake r)))
        (is (re-find #"at stake, for 1 changed: 3 claims, 4 arguments, 1 obligations, 2 served, 0 decisions"
                     (liveness/text r))))
      (is (not (contains? (liveness/report (db) {:code? false}) :at-stake))))))
