(ns fukan.fabric.admission-model
  "The statement types' REFERENCE MODEL: admission, in miniature (doc/STACK.md §8). Memory-heavy
   work must never take the machine down; one gate admits every heavy start.

     intent   HeavyStart (root)   Host (root)   Person (root)
                 ▲ r-gate (formal)   ▲ r-admission (formal)
     design   admission ⊃ gate, launcher, batch-launcher      core ▲ r-core (not formal)
     impl     (the code plane)

   - the requirement `never-down` is REFINED into `begins-when-fits`, `room-spares-work` and
     `waiting-ordered`, which the formal link passes to the gate as obligations; `told-at-once`, a
     requirement of the Person's, states no fit and nothing answers for it;
   - the world assumption `memavail-good`, about the Host, carries a watch; `starts-rare`, about
     HeavyStart, is passed down too — and acceptance never meets its obligation;
   - the gate's obligation from `begins-when-fits` is FULFILLED by a gate guarantee, a gate rely
     and the Host assumption (W, S ⊢ R); one rely is argued by composition from the launcher,
     `gate-classed` is DISCHARGED by the guarantee of `core`, the neighbour it reads — no whole holds
     the two — one GROUNDED in the Host assumption, one only accepted. A change to the core reaches
     through the discharge and the fulfilment to `begins-when-fits` and `never-down`;
   - `no-bypass`, a fourth part of `never-down`, is passed to admission alone (r-admission cancels
     the rest, r-gate cancels it): admission FULFILS it from `admission-gated`, which it COMPOSES
     from the two launchers' guarantees — the chain the at-stake reading walks from one launcher
     up to the requirement;
   - two decisions stand: `waiter-order` (betting on the Host assumption, introducing the gate's
     ordering guarantee) and `gate-place` (introducing the gate itself).

   The model is DATA — `forms` — evaluated into a namespace by `model!`, so a test can plant one
   break beside it (`extra`) and see exactly the law it offends fire; `ledger` is its ledger. The
   test is `fukan.fabric.admission-test`."
  (:require [fukan.fabric.ledger :as ledger]
            [fukan.fabric.support :as f]))

(def forms
  "The good model, as forms to evaluate."
  '[(Grouping HeavyStart "A start of memory-heavy work.")
    (Grouping Host "The machine the work runs on.")
    (Grouping Person "The person whose machine it is.")
    (Grouping gate "The admission gate.")
    (Grouping launcher "The launcher of heavy work.")
    (Grouping batch-launcher "The launcher of heavy batch work.")
    (Grouping admission "Admission: the gate in front of the launchers." {:child [gate launcher batch-launcher]})
    (Grouping core "The core, which hands admission every heavy start.")

    (Level intent "What admission is for." {:member [HeavyStart Host Person]})
    (Level design "How admission is built." {:above intent :member [admission gate launcher batch-launcher core]})
    (Level impl "The code." {:above design :produced-on "code"})

    ;; ── intent: requirements, and beliefs about what is given ─────────────────
    (Requirement never-down "Memory-heavy work never takes the machine down."
      {:owner HeavyStart :reads [HeavyStart] :source "judged" :stakeholder Person :priority "must"
       :characteristic "reliability" :fit "No out-of-memory kill of the host in a week of normal use."})
    (Requirement begins-when-fits "A heavy start begins only when it fits in memory."
      {:owner HeavyStart :reads [HeavyStart] :source "judged" :stakeholder Person :priority "must"
       :characteristic "reliability" :fit "No start is admitted whose need exceeds what is free."})
    (Requirement room-spares-work "Making room never destroys running work."
      {:owner HeavyStart :reads [HeavyStart] :source "judged" :stakeholder Person :priority "must"
       :characteristic "reliability" :fit "No running process is stopped to admit a start."})
    (Requirement waiting-ordered "No waiting start starves."
      {:owner HeavyStart :reads [HeavyStart] :source "judged" :stakeholder Person :priority "should"
       :characteristic "functional-suitability" :fit "Every waiting start is admitted within an hour."})
    (Requirement no-bypass "No heavy start bypasses the gate."
      {:owner HeavyStart :reads [HeavyStart] :source "judged" :stakeholder Person :priority "must"
       :characteristic "reliability" :fit "Every heavy start in a week of use was admitted by the gate."})
    (Requirement told-at-once "A start that can never fit is told so at once."
      {:owner Person :reads [Person] :source "judged" :characteristic "interaction-capability"})
    (Assumption memavail-good "MemAvailable is a good-enough estimate of free memory."
      {:owner Host :reads [Host] :source "judged" :criticality "high"
       :watch "An admitted start is killed for memory while MemAvailable said it fit."})
    (Assumption starts-rare "Heavy starts arrive at most a few a minute."
      {:owner HeavyStart :reads [HeavyStart] :source "judged" :criticality "low"})

    ;; ── links ─────────────────────────────────────────────────────────────────
    (Realizes r-gate "The gate is how heavy starts are admitted."
      {:lower gate :upper HeavyStart :formal true :cancels [never-down no-bypass]})
    (Realizes r-admission "Admission is how heavy starts come about: it answers for no start bypassing the gate."
      {:lower admission :upper HeavyStart :formal true
       :cancels [never-down begins-when-fits room-spares-work waiting-ordered starts-rare]})
    (Realizes r-core "The core is how a heavy start reaches admission." {:lower core :upper HeavyStart})

    ;; ── design: the gate's guarantees and relies ──────────────────────────────
    (Guarantee gate-reserves "The gate admits a start only when its need is under MemAvailable less a reserve."
      {:owner gate :reads [gate] :source "judged"})
    (Guarantee gate-fifo "The gate admits waiting starts first come, first served."
      {:owner gate :reads [gate] :source "judged"})
    (Guarantee launcher-asks "The launcher asks the gate before every heavy start."
      {:owner launcher :reads [launcher] :source "judged"})
    (Guarantee batch-asks "The batch launcher asks the gate before every heavy batch start."
      {:owner batch-launcher :reads [batch-launcher] :source "judged"})
    (Guarantee admission-gated "Every heavy start admission launches passes the gate."
      {:owner admission :reads [admission] :source "judged"})
    (Guarantee core-stamps "The core stamps every heavy start with its class."
      {:owner core :reads [core] :source "judged"})
    (Rely gate-classed "Every start the gate sees carries its class."
      {:owner gate :reads [core] :source "judged"})
    (Rely gate-sees-every-start "Every heavy start enters through the gate."
      {:owner gate :reads [gate launcher] :source "judged"})
    (Rely gate-free-is-real "Memory the host reports free can be committed."
      {:owner gate :reads [Host] :source "judged"})
    (Rely gate-clock "The host clock never runs backwards."
      {:owner gate :reads [Host] :source "judged"})

    ;; ── arguments ─────────────────────────────────────────────────────────────
    (Justification refine-never-down "The machine stays up when starts fit, room spares work, nothing starves."
      {:owner HeavyStart :target never-down :premises [begins-when-fits room-spares-work waiting-ordered no-bypass]
       :form "refinement"})
    (Justification fulfil-fits "Admitting a classed start under MemAvailable less a reserve admits only what fits, MemAvailable being good."
      {:owner gate :target (Obligation {:link r-gate :claim begins-when-fits}) :premises [gate-reserves gate-classed memavail-good]
       :form "fulfilment"})
    (Justification compose-gated "Both launchers ask the gate first, so every start admission launches passes it."
      {:owner admission :target admission-gated :premises [launcher-asks batch-asks] :form "composition"})
    (Justification fulfil-no-bypass "Every start admission launches passes the gate, so none bypasses it."
      {:owner admission :target (Obligation {:link r-admission :claim no-bypass}) :premises [admission-gated]
       :form "fulfilment"})
    (Justification discharge-entry "The launcher asks the gate first, so every start enters through it."
      {:owner admission :target gate-sees-every-start :premises [launcher-asks] :form "composition"})
    (Justification discharge-classed "The core stamps every start with its class, so every start the gate sees carries one."
      {:owner gate :target gate-classed :premises [core-stamps] :form "discharge"})
    (Justification ground-free "Reported free memory is real when MemAvailable is a good estimate."
      {:owner gate :target gate-free-is-real :premises [memavail-good] :form "grounding"})

    ;; ── decisions ─────────────────────────────────────────────────────────────
    (Decision waiter-order "Waiting starts are admitted first come, first served."
      {:question "In what order are waiting starts admitted?" :chosen "first come, first served"
       :declined [(Declined {:option "smallest first" :why "a large start would wait for ever"})]
       :criteria [waiting-ordered] :bets [memavail-good] :introduces [gate-fifo]})
    (Decision gate-place "Admission is decided at one gate in front of every heavy start."
      {:question "Where is admission decided?" :chosen "one gate" :introduces [gate]})])

(def ^:private refers
  '[[fukan.common.vocab.grouping :refer [Grouping]]
    [fukan.fabric.level :refer [Level]]
    [fukan.fabric.claim :refer [Claim Guarantee Rely Assumption Requirement]]
    [fukan.fabric.realizes :refer [Realizes Obligation]]
    [fukan.fabric.justification :refer [Justification]]
    [fukan.fabric.decision :refer [Decision Declined]]])

(defn model!
  "Evaluate the model's `forms`, then `extra`, into a fresh namespace `ns-sym`; its name, in a
   vector, for `fukan.fabric.support/build`. `replaced` maps the name a form defines to the forms
   evaluated in its place — none, to leave it out — so a variant can change what the good model
   already says."
  ([ns-sym] (model! ns-sym []))
  ([ns-sym extra] (model! ns-sym extra {}))
  ([ns-sym extra replaced]
   (remove-ns ns-sym)
   (binding [*ns* (create-ns ns-sym)]
     (refer-clojure)
     (apply require refers)
     (doseq [form (concat (mapcat #(get replaced (second %) [%]) forms) extra)] (eval form)))
   [ns-sym]))

(defn id
  "The identity of the node `nm` of the model evaluated into `ns-sym`."
  [ns-sym nm]
  (str ns-sym "/" nm))

(defn ledger
  "The good model's ledger, against the digests of `db0`, the model in `ns-sym` built with no
   ledger."
  [ns-sym db0]
  (let [i   (partial id ns-sym)
        ev  (fn [rid nm verdict t] (f/evidence db0 rid (i nm) verdict t))
        acc (fn [rid nm t] {:id rid :of (i nm) :read (f/digest db0 (i nm)) :by "test" :at (f/at t)})
        ob  (fn [l c] [(ledger/obligation-id (i l) (i c))
                       (ledger/obligation-id (f/digest db0 (i l)) (f/digest db0 (i c)))])]
    [;; two of the three refinements hold; nothing yet says no waiting start starves
     (ev "e-begins" "begins-when-fits" :holds 10)
     (ev "e-room" "room-spares-work" :holds 10)
     (ev "e-no-bypass" "no-bypass" :holds 10)
     ;; the arguments' own verdicts
     (ev "e-refine" "refine-never-down" :holds 10)
     (ev "e-fulfil" "fulfil-fits" :holds 10)
     (ev "e-discharge" "discharge-entry" :holds 10)
     (ev "e-ground" "ground-free" :holds 10)
     (ev "e-discharge-classed" "discharge-classed" :holds 10)
     (ev "e-compose" "compose-gated" :holds 10)
     (ev "e-fulfil-bypass" "fulfil-no-bypass" :holds 10)
     ;; the design's guarantees hold
     (ev "e-reserves" "gate-reserves" :holds 10)
     (ev "e-fifo" "gate-fifo" :holds 10)
     (ev "e-asks" "launcher-asks" :holds 10)
     (ev "e-batch" "batch-asks" :holds 10)
     (ev "e-gated" "admission-gated" :holds 10)
     (ev "e-stamps" "core-stamps" :holds 10)
     ;; beliefs about the world, accepted at their current digests; a rely only accepted
     (acc "a-memavail" "memavail-good" 10)
     (acc "a-rare" "starts-rare" 10)
     (acc "a-clock" "gate-clock" 10)
     ;; the gate's obligation to spare running work is checked directly
     (let [[s d] (ob "r-gate" "room-spares-work")]
       (f/evidence db0 "e-room-ob" s :holds 10 :subject-digest d))
     ;; the gate's obligation from a world assumption, ACCEPTED — which does not meet it
     (let [[s d] (ob "r-gate" "starts-rare")]
       {:id "a-rare-ob" :of s :read d :by "test" :at (f/at 10)})]))
