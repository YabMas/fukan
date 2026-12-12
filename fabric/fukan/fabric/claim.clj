(ns fukan.fabric.claim
  "Fabric — `Claim`: a predicate applied to an element (fabric model v0.7 §5.2). The claim's TEXT
   is its docstring; its identity is its `:entity/id`, so rewording it moves its digest and not
   what points at it.

   - `:owner` — exactly one element, who answers for it. Optional: a claim with no owner is
     UNASSIGNED (§8.3), tolerated while a theory is formed and never wanted.
   - `:reads` — the footprint, what a verdict on it may read. Never a list of co-owners.
   - `:kind` — a guarantee (what the owner promises) or an assumption (what it relies on).
   - `:source` — computed (a rule over the model answers it) or judged (a recorded verdict does).

   A claim's level is its owner's (the relation `fabric-level-of`).

   COMPUTED claims are answered by two OPEN relations, `fabric-computed-holds` and `fabric-computed-fails`: a
   vocabulary adds a body for each claim its rules decide, by a derived relation feeding one of
   them — `(defrelation :x \"…\" (:sub :fabric-computed-holds) [?c ?c] […])`. A computed claim no body
   answers is neither held nor failed."
  (:require [fukan.canvas.core.structure :refer [defstructure defrelation]]
            [fukan.common.vocab.grouping]
            [fukan.fabric.level]
            [fukan.fabric.produced]))

(defrelation :fabric-computed-holds
  "`(fabric-computed-holds ?c ?c)` — a rule over the current model answers the computed claim `?c`:
   it holds. Open: a vocabulary contributes a body per claim it decides.

   Two heads, `computed-holds` and `computed-fails`, rather than one `(computed ?claim ?verdict)`:
   a contributed body cannot bind a literal verdict (fukan's datalog has no binding expression),
   so the verdict is which head a body feeds. The claim stands in both columns because an
   inclusion feeds a binary head.")

(defrelation :fabric-computed-fails
  "`(fabric-computed-fails ?c ?c)` — a rule over the current model answers the computed claim `?c`: it
   fails. Open, as `computed-holds`.")

(defrelation :fabric-computed-holds-floor
  "The floor of the open `computed-holds` head: a contribution deriving NOTHING. A rule no body
   defines does not exist to the engine, so without a floor a model whose vocabularies decide no
   claim would be undecidable rather than merely undecided. It reads an attribute no structure
   stores."
  (:sub :fabric-computed-holds)
  [?c ?c]
  [[?c :fabric/never-computed true]])

(defrelation :fabric-computed-fails-floor
  "The floor of the open `computed-fails` head, as `computed-holds-floor`."
  (:sub :fabric-computed-fails)
  [?c ?c]
  [[?c :fabric/never-computed true]])

(defstructure Claim
  "A predicate applied to an element: its docstring is the statement, `:owner` the element
   answering for it, `:reads` what a verdict may read, `:kind` and `:source` how it is meant and
   how it is answered."
  {:owner  [:? Any]
   :reads  [:+ Any]
   :kind   [:enum "guarantee" "assumption"]
   :source [:enum "computed" "judged"]}

  (law "a claim's owner is at some level — an element in no level owns no claim"
    {:key :fabric/owner-in-no-level
     :offenders [?c ?o]
     :where [(is ?c ::Claim) (owner ?c ?x) (fabric-resolves ?x ?o) (not-join [?o] (fabric-level-of ?o ?l))]})

  (law "L9 — every element a claim reads is in its owner's interior, or one its owner has an assumption about"
    {:key :fabric/footprint
     :offenders [?c ?n]
     :where [(is ?c ::Claim) (fabric-claim-owner ?c ?u) (fabric-claim-reads ?c ?n)
             (not (fabric-in-interior ?n ?u))
             (not (fabric-assumed-about ?u ?n))]}))

;; ── reading a claim ─────────────────────────────────────────────────────────

(defrelation :fabric-claim-owner
  "The element `?u` answering for the claim `?c`."
  [?c ?u]
  [(is ?c ::Claim) (owner ?c ?x) (fabric-resolves ?x ?u)])

(defrelation :fabric-claim-reads
  "An element `?n` the claim `?c` reads — a `Produced` mention resolved to its node."
  [?c ?n]
  [(is ?c ::Claim) (reads ?c ?x) (fabric-resolves ?x ?n)])

(defrelation :fabric-guarantee
  "`?c` is a guarantee — what its owner promises."
  [?c]
  [(is ?c ::Claim) [?c :val/kind "guarantee"]])

(defrelation :fabric-assumption
  "`?c` is an assumption — what its owner relies on from outside itself."
  [?c]
  [(is ?c ::Claim) [?c :val/kind "assumption"]])

(defrelation :fabric-assumed-about
  "The unit `?u` has an assumption reading `?n`."
  [?u ?n]
  [(fabric-claim-owner ?a ?u) (fabric-assumption ?a) (fabric-claim-reads ?a ?n)])

;; ── units and interiors (§6.1, §9.3) ─────────────────────────────────────────

(defrelation :fabric-unit
  "`?u` owns a node: a claim, or an obligation a formal link passes it (`obligation-owner`,
   declared with the link in `fukan.fabric.realizes`)."
  [?u]
  [(fabric-claim-owner ?c ?u)]
  [(fabric-obligation-owner ?l ?c ?u)])

(defrelation :fabric-boundary
  "`(fabric-boundary ?x ?x)` — `?x` stands alone: an interior that reaches it stops there, and
   neither it nor anything below it is inside the unit above. OPEN: a vocabulary DECLARES a
   boundary, by a derived relation feeding this head — `(defrelation :x \"…\" (:sub
   :fabric-boundary) [?x ?x] […])`.

   Owning a claim never makes one: who answers for something (`fabric-unit`) and where structure
   stops are separate questions. Were the interior to stop at every unit, an element would turn
   opaque to its container the moment it was given a claim, and the container's claims about it
   would fail L9 — structure changed by nothing but ownership. Binary, with the element in both
   columns, because an inclusion feeds a binary head (as `fabric-computed-holds`).")

(defrelation :fabric-boundary-floor
  "The floor of the open `fabric-boundary` head: a contribution deriving NOTHING, so the head
   exists to the engine in a model that declares no boundary. It reads an attribute no structure
   stores."
  (:sub :fabric-boundary)
  [?x ?x]
  [[?x :fabric/never-bounded true]])

(defrelation :fabric-inside
  "`?x` is in the interior of the unit `?u`: reached from it by `contains`, inward, stopping at a
   declared boundary (`fabric-boundary`). A part that is a unit itself — it owns claims of its
   own — stays inside: ownership is not structure."
  [?x ?u]
  [(fabric-unit ?u) (contains ?u ?x) (not (fabric-boundary ?x ?x))]
  [(fabric-inside ?y ?u) (contains ?y ?x) (not (fabric-boundary ?x ?x))])

(defrelation :fabric-in-interior
  "`?x` is in `interior(?u)` — the unit itself, or inside it."
  [?x ?u]
  [(fabric-unit ?u) (identity ?u ?i) (identity ?x ?i)]
  [(fabric-inside ?x ?u)])
