(ns fukan.fabric.realizes
  "Fabric — `Realizes`: the authored purpose link (fabric model v0.7 §4.4, §6.3). `:lower` is how
   `:upper` is brought about, one level down.

   A FORMAL link passes every claim γ of `:upper` it does not `:cancel` to `:lower` as an
   OBLIGATION ω(ℓ, γ): owned by the lower element, of γ's kind, reading γ under the link.

   OBLIGATIONS ARE PAIRS. ω(ℓ, γ) is not a node of the model: every relation over obligations
   carries the two columns `?l ?c`. Where something must NAME one:

   - authored (a justification's target): the `Obligation` value `{:link ℓ :claim γ}`, content-
     deduped, so two mentions of one pair are one node — `(fabric-names-obligation ?o ?l ?c)` reads it;
   - in the ledger: the identity string `<ℓ id>⊗<γ id>`, and as a digest `<ℓ digest>⊗<γ digest>`
     — the ledger producer splits both into their halves, so no rule needs string arithmetic
     (fukan's datalog has none). See `fukan.fabric.ledger/obligation-id`.

   An obligation's digest combines its link's and its claim's: rewording either moves it."
  (:require [fukan.canvas.core.structure :refer [defstructure defrelation]]
            [fukan.fabric.level]
            [fukan.fabric.produced]
            [fukan.fabric.claim :refer [Claim]]))

(defstructure Realizes
  "`:lower` brings `:upper` about, one level down. `:formal` makes the link pass `:upper`'s claims
   down as obligations, except those it `:cancels` — which a lower element that stands on its own
   cancels, and then states its own."
  {:lower   Any
   :upper   Any
   :formal  [:? :boolean]
   :cancels [:* Claim]}

  (law "L2 — a link joins an element to one at the level directly above it"
    {:key :fabric/realizes-off-the-ladder
     :offenders [?l]
     :rules [[(steps-up ?l) (fabric-realizes-ends ?l ?x ?y) (fabric-level-of ?x ?a) (fabric-level-of ?y ?b) (above ?a ?b)]]
     :where [(is ?l ::Realizes) (not (steps-up ?l))]})

  (law "L4 — a link cancels only claims of its upper element"
    {:key :fabric/cancels-foreign-claim
     :offenders [?l ?c]
     :where [(is ?l ::Realizes) (cancels ?l ?c) (fabric-realizes-ends ?l ?x ?u)
             (not (fabric-claim-owner ?c ?u))]}))

(defstructure ^:value Obligation
  "The obligation ω(`:link`, `:claim`) named in an authored slot — what a fulfilment
   justification argues for."
  {:link  Realizes
   :claim Claim}

  (law "an Obligation names a pair its link actually passes down"
    {:key :fabric/obligation-not-passed
     :offenders [?o]
     :where [(fabric-names-obligation ?o ?l ?c) (not (fabric-obligation ?l ?c))]}))

(defrelation :fabric-realizes-ends
  "The link `?l` joins `?lower` to `?upper`, each resolved to the node it means."
  [?l ?lower ?upper]
  [(is ?l ::Realizes) (lower ?l ?x) (upper ?l ?y) (fabric-resolves ?x ?lower) (fabric-resolves ?y ?upper)])

(defrelation :fabric-realizes-link
  "`?lower` realizes `?upper` — through some link, formal or not, or because the code `?lower` is
   the realization a correspondence pairs with the design element `?upper` (a namespace with its
   Module, a function with its Operation): a design written in a canvas says what code realizes it
   by correspondence, a design held as facts by `Realizes` links, and the fabric reads both alike."
  [?lower ?upper]
  [(fabric-realizes-ends ?l ?lower ?upper)]
  [(corresponds ?upper ?lower)])

(defrelation :fabric-obligation
  "ω(`?l`, `?c`) exists: `?l` is formal, `?c` is a claim of its upper element, and `?l` does not
   cancel it."
  [?l ?c]
  [(is ?l ::Realizes) [?l :val/formal true] (fabric-realizes-ends ?l ?x ?u) (fabric-claim-owner ?c ?u)
   (not (cancels ?l ?c))])

(defrelation :fabric-obligation-owner
  "`?u` owns ω(`?l`, `?c`) — the link's lower element."
  [?l ?c ?u]
  [(fabric-obligation ?l ?c) (fabric-realizes-ends ?l ?u ?y)])

(defrelation :fabric-names-obligation
  "The `Obligation` value `?o` names the pair (`?l`, `?c`)."
  [?o ?l ?c]
  [(is ?o ::Obligation) (link ?o ?l) (claim ?o ?c)])
