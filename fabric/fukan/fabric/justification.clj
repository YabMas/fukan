(ns fukan.fabric.justification
  "Fabric — `Justification`: an argument that a target node follows from an ordered list of
   premises (fabric model v0.7 §8.1–8.2). It has an owner, and is itself judged and rebuttable.

   This phase builds the AUTHORED origins, one `:form` each:

   | form          | target                                             | premises                    |
   |---------------|----------------------------------------------------|-----------------------------|
   | `composition` | a guarantee of the owner, or a rely of one of its parts | guarantees of its parts |
   | `fulfilment`  | an obligation the owner carries (an `Obligation`)  | the owner's own guarantees and relies, and world assumptions (any owner's) |
   | `grounding`   | a rely of the owner                                | world assumptions, one or more |
   | `discharge`   | a rely of the owner                                | guarantees, one or more, each of an element the rely reads or a part of one — never the owner's own |
   | `refinement`  | a requirement of the owner                         | requirements, one or more   |

   A fulfilment is Jackson's W, S ⊢ R: the realizer's specification, with what it believes of the
   world, establishes what was asked of it. Its specification is what it guarantees and what it
   relies on of its neighbours: a rely premise is met exactly when the rely is — discharged, or
   accepted. A grounding rests a rely on beliefs about the world; a DISCHARGE rests it on what the
   neighbour it reads guarantees (assume–guarantee, doc/STACK.md §5–§6), so a change to the
   neighbour reaches through the rely to what rests on it. A composition discharges a part's rely
   from the WHOLE (it owns the argument); a discharge is the relier's own, and needs no whole the
   two share. A refinement narrows a requirement into requirements that together establish it — AND
   only: it is met as any justification is, when its own verdict holds and every premise is met
   (doc/STACK.md §6). A rely here is a `Rely`, or a bare claim of kind \"assumption\"
   (`fabric-rely`). Minted justifications (adoption, permission) are out of this phase.

   CIRCULARITY. No form derives a guarantee, a requirement or a world assumption from a rely: a
   rely is a premise of a fulfilment alone, whose target is an obligation, never a premise. So two
   elements relying on each other, each discharged by the other's guarantees, is not circular
   reasoning — each guarantee stands on its own evidence. A cycle of support between claims is
   refused by L6, and `met` — positive recursion, a least fixpoint — never meets a claim whose only
   support runs round one.

   A justification may be read from any number of `:perspective`s and must hold from each: a
   composition's parts are then the owner's parts seen from every one of them, and a discharge's
   the parts of what its rely reads (`fabric-unit-part-from`); with none, under no perspective.

   `:premises` is ORDERED: `met` walks it in order, which is what keeps the recursion positive
   (\"no premise is unmet\" is unstratifiable — spike V1)."
  (:require [fukan.canvas.core.structure :refer [defstructure defrelation]]
            [fukan.fabric.claim :refer [Claim]]
            [fukan.fabric.realizes]))

(defstructure ^:statement Justification
  "An argument: its `:target` follows from its `:premises`, in the `:form` of one authored origin.
   The docstring states the argument; `:owner` answers for it."
  {:owner       Any
   :target      Any
   :premises    [:* Claim]
   :form        [:enum "composition" "fulfilment" "grounding" "discharge" "refinement"]
   :perspective [:* Any]}

  (law "L5 — a justification's target is not among its premises"
    {:key :fabric/justification-self-premise
     :offenders [?j]
     :where [(target ?j ?t) (fabric-premise ?j ?i ?t)]})

  (law "L5 — every premise is a guarantee, or a world assumption in a fulfilment or a grounding, or a rely in a fulfilment, or a requirement in a refinement"
    {:key :fabric/premise-not-guarantee
     :offenders [?j ?p]
     ;; one body per form, each negating unary relations only — never a pairing of a premise with
     ;; what it may be
     :rules [[(unfit-premise ?j ?p) (is ?j ::Justification) [?j :val/form "composition"] (fabric-premise ?j ?i ?p) (not (fabric-guarantee ?p))]
             [(unfit-premise ?j ?p) (is ?j ::Justification) [?j :val/form "fulfilment"] (fabric-premise ?j ?i ?p) (not (fabric-guarantee ?p))
              (not (fabric-world-assumption ?p)) (not (fabric-rely ?p))]
             [(unfit-premise ?j ?p) (is ?j ::Justification) [?j :val/form "grounding"] (fabric-premise ?j ?i ?p) (not (fabric-guarantee ?p))
              (not (fabric-world-assumption ?p))]
             [(unfit-premise ?j ?p) (is ?j ::Justification) [?j :val/form "discharge"] (fabric-premise ?j ?i ?p) (not (fabric-guarantee ?p))]
             [(unfit-premise ?j ?p) (is ?j ::Justification) [?j :val/form "refinement"] (fabric-premise ?j ?i ?p) (not (fabric-guarantee ?p))
              (not (fabric-requirement ?p))]]
     :where [(unfit-premise ?j ?p)]})

  (law "L5 — a composition argues a guarantee of its owner, or a rely of one of the owner's parts, from guarantees of its parts"
    {:key :fabric/composition-form
     :offenders [?j]
     ;; the owner's parts are read from each of the justification's perspectives, if it has any —
     ;; a part from one of them and not another is unfit — each negation over one relation's whole
     ;; domain, never a pairing of justifications with parts
     :rules [[(fits ?j) (fabric-justification-owner ?j ?w) (target ?j ?t) (fabric-guarantee ?t) (fabric-claim-owner ?t ?w)]
             [(fits ?j) (fabric-justification-owner ?j ?w) (not (fabric-perspectival ?j)) (target ?j ?t)
              (fabric-rely ?t) (fabric-claim-owner ?t ?p) (fabric-unit-part ?p ?w)]
             [(fits ?j) (fabric-perspective-of ?j ?q) (fabric-justification-owner ?j ?w) (target ?j ?t)
              (fabric-rely ?t) (fabric-claim-owner ?t ?p) (fabric-unit-part-from ?p ?w ?q)]
             [(stray ?j) (fabric-justification-owner ?j ?w) (not (fabric-perspectival ?j)) (fabric-premise ?j ?i ?g)
              (fabric-claim-owner ?g ?p) (not (fabric-unit-part ?p ?w))]
             [(stray ?j) (fabric-perspective-of ?j ?q) (fabric-justification-owner ?j ?w) (fabric-premise ?j ?i ?g)
              (fabric-claim-owner ?g ?p) (not (fabric-unit-part-from ?p ?w ?q))]
             [(unfit ?j) (is ?j ::Justification) (not (fits ?j))]
             [(unfit ?j) (stray ?j)]
             [(unfit ?j) (fabric-perspective-of ?j ?q) (fabric-justification-owner ?j ?w) (target ?j ?t)
              (fabric-rely ?t) (fabric-claim-owner ?t ?p) (not (fabric-unit-part-from ?p ?w ?q))]]
     :where [(is ?j ::Justification) [?j :val/form "composition"] (unfit ?j)]})

  (law "L5 — a fulfilment argues an obligation its owner carries, from the owner's own guarantees and relies, and world assumptions"
    {:key :fabric/fulfilment-form
     :offenders [?j]
     :rules [[(fits ?j) (fabric-justification-owner ?j ?u) (target ?j ?o) (fabric-names-obligation ?o ?l ?c)
              (fabric-obligation-owner ?l ?c ?u)]
             [(stray ?j) (fabric-justification-owner ?j ?u) (fabric-premise ?j ?i ?g) (not (fabric-claim-owner ?g ?u))
              (not (fabric-world-assumption ?g))]
             [(unfit ?j) (is ?j ::Justification) (not (fits ?j))]
             [(unfit ?j) (stray ?j)]]
     :where [(is ?j ::Justification) [?j :val/form "fulfilment"] (unfit ?j)]})

  (law "L5 — a grounding argues a rely of its owner from one or more world assumptions"
    {:key :fabric/grounding-form
     :offenders [?j]
     :rules [[(fits ?j) (fabric-justification-owner ?j ?u) (target ?j ?t) (fabric-rely ?t) (fabric-claim-owner ?t ?u)]
             [(unfit ?j) (is ?j ::Justification) (not (fits ?j))]
             [(unfit ?j) (is ?j ::Justification) (not (fabric-premised ?j))]
             [(unfit ?j) (fabric-premise ?j ?i ?p) (not (fabric-world-assumption ?p))]]
     :where [(is ?j ::Justification) [?j :val/form "grounding"] (unfit ?j)]})

  (law "L5 — a refinement argues a requirement of its owner from one or more requirements"
    {:key :fabric/refinement-form
     :offenders [?j]
     :rules [[(fits ?j) (fabric-justification-owner ?j ?u) (target ?j ?t) (fabric-requirement ?t) (fabric-claim-owner ?t ?u)]
             [(unfit ?j) (is ?j ::Justification) (not (fits ?j))]
             [(unfit ?j) (is ?j ::Justification) (not (fabric-premised ?j))]
             [(unfit ?j) (fabric-premise ?j ?i ?p) (not (fabric-requirement ?p))]]
     :where [(is ?j ::Justification) [?j :val/form "refinement"] (unfit ?j)]})

  (law "L6 — support is well-founded: no claim supports itself through justifications"
    {:scope :global
     :key :fabric/support-cyclic
     :offenders [?c]
     :rules [[(supports ?p ?t) (fabric-premise ?j ?i ?p) (target ?j ?t) (is ?t Claim)]
             [(supports+ ?p ?t) (supports ?p ?t)]
             [(supports+ ?p ?t) (supports ?p ?m) (supports+ ?m ?t)]]
     :where [(supports+ ?c ?c)]})

  (law "L5 — a discharge argues a rely of its owner from one or more guarantees, each owned by an element the rely reads or a part of one, never by the owner"
    {:key :fabric/discharge-form
     :offenders [?j]
     ;; what the rely reads, and the parts of it — read from each of the justification's
     ;; perspectives, if it has any, as a composition reads its owner's parts. Every rule is led by
     ;; the discharge, so each negation reaches the neighbours of discharges alone, never every
     ;; claim's reads paired with parts.
     :rules [[(fits ?j) (fabric-justification-owner ?j ?u) (target ?j ?t) (fabric-rely ?t) (fabric-claim-owner ?t ?u)]
             [(near ?j ?p) (is ?j ::Justification) [?j :val/form "discharge"] (target ?j ?t) (fabric-claim-reads ?t ?p)]
             [(near ?j ?p) (is ?j ::Justification) [?j :val/form "discharge"] (not (fabric-perspectival ?j)) (target ?j ?t)
              (fabric-claim-reads ?t ?n) (fabric-unit-part ?p ?n)]
             [(near-from ?j ?p ?q) (is ?j ::Justification) [?j :val/form "discharge"] (fabric-perspective-of ?j ?q) (target ?j ?t)
              (fabric-claim-reads ?t ?p)]
             [(near-from ?j ?p ?q) (is ?j ::Justification) [?j :val/form "discharge"] (fabric-perspective-of ?j ?q) (target ?j ?t)
              (fabric-claim-reads ?t ?n) (fabric-unit-part-from ?p ?n ?q)]
             [(stray ?j) (is ?j ::Justification) [?j :val/form "discharge"] (fabric-justification-owner ?j ?u) (fabric-premise ?j ?i ?g)
              (fabric-claim-owner ?g ?u)]
             [(stray ?j) (is ?j ::Justification) [?j :val/form "discharge"] (not (fabric-perspectival ?j)) (fabric-premise ?j ?i ?g)
              (fabric-claim-owner ?g ?p) (not (near ?j ?p))]
             [(stray ?j) (is ?j ::Justification) [?j :val/form "discharge"] (fabric-perspective-of ?j ?q) (fabric-premise ?j ?i ?g)
              (fabric-claim-owner ?g ?p) (not (near-from ?j ?p ?q))]
             [(unfit ?j) (is ?j ::Justification) (not (fits ?j))]
             [(unfit ?j) (is ?j ::Justification) (not (fabric-premised ?j))]
             [(unfit ?j) (stray ?j)]]
     :where [(is ?j ::Justification) [?j :val/form "discharge"] (unfit ?j)]}))

(defrelation :fabric-justification-owner
  "The element `?u` answering for the justification `?j`."
  [?j ?u]
  [(is ?j ::Justification) (owner ?j ?x) (fabric-resolves ?x ?u)])

(defrelation :fabric-premise
  "The `?i`-th premise of `?j` is the claim `?p` (`?i` is the authored position)."
  [?j ?i ?p]
  [(is ?j ::Justification) [?r :rel/from ?j] [?r :rel/kind :premises] [?r :rel/to ?p]
   [?r :rel/order ?i]])

(defrelation :fabric-unit-part
  "`?x` is a part of `?p` (§9.3): a unit contained in it, directly or through its interior."
  [?x ?p]
  [(fabric-unit ?x) (contains ?p ?x)]
  [(fabric-unit ?x) (contains ?y ?x) (fabric-inside ?y ?p)])

(defrelation :fabric-unit-part-from
  "`?x` is a part of `?p` seen from the perspective `?persp`: a unit contained in it, directly or
   through its interior from there (`fabric-inside-from`). Led by the perspective, as that interior."
  [?x ?p ?persp]
  [(fabric-perspective ?persp) (fabric-unit ?x) (contains ?p ?x)]
  [(fabric-inside-from ?y ?p ?persp) (contains ?y ?x) (fabric-unit ?x)])

;; ── the premise walk (spike V1): first, next, last — no arithmetic ───────────

(defrelation :fabric-premise-earlier
  "`?j` has a premise before position `?i`."
  [?j ?i]
  [(fabric-premise ?j ?i ?p) (fabric-premise ?j ?k ?q) [(< ?k ?i)]])

(defrelation :fabric-premise-later
  "`?j` has a premise after position `?i`."
  [?j ?i]
  [(fabric-premise ?j ?i ?p) (fabric-premise ?j ?k ?q) [(> ?k ?i)]])

(defrelation :fabric-premise-between
  "`?j` has a premise strictly between positions `?i` and `?k`."
  [?j ?i ?k]
  [(fabric-premise ?j ?i ?p) (fabric-premise ?j ?k ?q) (fabric-premise ?j ?m ?r) [(< ?i ?m)] [(< ?m ?k)]])

(defrelation :fabric-premise-next
  "Position `?k` follows position `?i` among `?j`'s premises, nothing in between."
  [?j ?i ?k]
  [(fabric-premise ?j ?i ?p) (fabric-premise ?j ?k ?q) [(< ?i ?k)] (not (fabric-premise-between ?j ?i ?k))])

(defrelation :fabric-premise-first
  "`?p` is `?j`'s first premise, at position `?i`."
  [?j ?i ?p]
  [(fabric-premise ?j ?i ?p) (not (fabric-premise-earlier ?j ?i))])

(defrelation :fabric-premise-last
  "`?i` is the position of `?j`'s last premise."
  [?j ?i]
  [(fabric-premise ?j ?i ?p) (not (fabric-premise-later ?j ?i))])

(defrelation :fabric-premised
  "`?j` has at least one premise."
  [?j]
  [(fabric-premise ?j ?i ?p)])
