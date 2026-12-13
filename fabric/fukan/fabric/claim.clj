(ns fukan.fabric.claim
  "Fabric — `Claim`: a predicate applied to an element (fabric model v0.7 §5.2). The claim's TEXT
   is its docstring; its identity is its `:entity/id`, so rewording it moves its digest and not
   what points at it.

   - `:owner` — exactly one element, who answers for it. Optional: a claim with no owner is
     UNASSIGNED (§8.3), tolerated while a theory is formed and never wanted.
   - `:reads` — the footprint, what a verdict on it may read. Never a list of co-owners.
   - `:kind` — a guarantee (what the owner promises) or an assumption (what it relies on).
   - `:source` — computed (a rule over the model answers it) or judged (a recorded verdict does).
   - `:perspective` — the elements it is read FROM, any number: it must hold from EACH, its owner's
     interior seen from there (`fabric-in-interior-from`). With none, it is read under no
     perspective: the interior only a perspective-free boundary stops.

   - `:instance-of` — the `Generic` this claim is one instance of, when it is one: the generic's
     statement, made of the one element the claim reads and is owned by.

   A claim's level is its owner's (the relation `fabric-level-of`).

   COMPUTED claims are answered by two OPEN relations, `fabric-computed-holds` and `fabric-computed-fails`: a
   vocabulary adds a body for each claim its rules decide, by a derived relation feeding one of
   them — `(defrelation :x \"…\" (:sub :fabric-computed-holds) [?c ?c] […])`. A computed claim no body
   answers is neither held nor failed."
  (:require [fukan.canvas.core.structure :refer [defstructure defrelation]]
            [fukan.common.vocab.grouping]
            [fukan.fabric.level]
            [fukan.fabric.produced]
            [fukan.fabric.generic :refer [Generic]]))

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
  {:owner       [:? Any]
   :reads       [:+ Any]
   :kind        [:enum "guarantee" "assumption"]
   :source      [:enum "computed" "judged"]
   :perspective [:* Any]
   :instance-of [:? Generic]}

  (law "a claim's owner is at some level — an element in no level owns no claim"
    {:key :fabric/owner-in-no-level
     :offenders [?c ?o]
     :where [(is ?c ::Claim) (owner ?c ?x) (fabric-resolves ?x ?o) (not-join [?o] (fabric-level-of ?o ?l))]})

  (law "an instance reads its own element and nothing else"
    {:key :fabric/instance-reads-beyond-its-element
     :offenders [?c ?n]
     :where [(fabric-instance-of ?c ?g) (fabric-claim-owner ?c ?u) (fabric-claim-reads ?c ?n) [(not= ?n ?u)]]})

  (law "an instance has an owner — the element it is about"
    {:key :fabric/instance-unowned
     :offenders [?c]
     :where [(fabric-instance-of ?c ?g) (not-join [?c] (fabric-claim-owner ?c ?u))]})

  (law "an instance is of its generic's kind and source"
    {:key :fabric/instance-unlike-its-generic
     :offenders [?c ?g]
     :rules [[(differs ?c ?g) [?c :val/kind ?a] [?g :val/kind ?b] [(not= ?a ?b)]]
             [(differs ?c ?g) [?c :val/source ?a] [?g :val/source ?b] [(not= ?a ?b)]]]
     :where [(fabric-instance-of ?c ?g) (differs ?c ?g)]})

  (law "one instance of a generic per element"
    {:scope :global
     :key :fabric/instance-twice
     :offenders [?a ?b]
     :where [(fabric-instance-of ?a ?g) (fabric-instance-of ?b ?g) (fabric-claim-owner ?a ?u)
             (fabric-claim-owner ?b ?u) [(< ?a ?b)]]})

  (law "L9 — every element a claim reads is in its owner's interior, or one its owner has an assumption about"
    {:key :fabric/footprint
     :offenders [?c ?n]
     ;; read from each of the claim's perspectives, if it has any: a read outside the interior from
     ;; one of them is an offender. Each body negates one relation over its whole domain: the
     ;; perspective-free interior, or the interior from each perspective — never a pairing of
     ;; claims with interiors.
     :rules [[(outside ?c ?n) (fabric-claim-owner ?c ?u) (fabric-claim-reads ?c ?n) (not (fabric-perspectival ?c))
              (not (fabric-in-interior ?n ?u))
              (not (fabric-assumed-about ?u ?n))]
             [(outside ?c ?n) (fabric-perspective-of ?c ?p) (fabric-claim-owner ?c ?u) (fabric-claim-reads ?c ?n)
              (not (fabric-in-interior-from ?n ?u ?p))
              (not (fabric-assumed-about ?u ?n))
              (not (fabric-assumed-about-from ?u ?n ?p))]]
     :where [(is ?c ::Claim) (outside ?c ?n)]}))

;; ── reading a claim ─────────────────────────────────────────────────────────

(defrelation :fabric-instance-of
  "The claim `?c` is an instance of the generic `?g`."
  [?c ?g]
  [(is ?c ::Claim) (instance-of ?c ?x) (fabric-resolves ?x ?g)])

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
  "The unit `?u` has an assumption reading `?n`, made from no perspective — so it holds from every
   perspective, and answers a claim read from any of them as well as one read from none."
  [?u ?n]
  [(fabric-claim-owner ?a ?u) (fabric-assumption ?a) (not (fabric-perspectival ?a)) (fabric-claim-reads ?a ?n)])

(defrelation :fabric-assumed-about-from
  "The unit `?u` has an assumption reading `?n`, made from the perspective `?p` (one of its
   perspectives). It answers only a claim read from `?p`: never a claim read under no perspective,
   which must hold from every perspective and is answered only by an assumption that does
   (`fabric-assumed-about`)."
  [?u ?n ?p]
  [(fabric-perspective-of ?a ?p) (fabric-assumption ?a) (fabric-claim-owner ?a ?u) (fabric-claim-reads ?a ?n)])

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

(defrelation :fabric-boundary-from
  "`(fabric-boundary-from ?x ?p)` — `?x` stands alone FROM THE PERSPECTIVE `?p`: an interior seen
   from `?p` stops there (`fabric-inside-from`), while from any other perspective `?x` stays inside
   its container. OPEN, as `fabric-boundary`: a vocabulary or facts file declares one by a derived
   relation feeding this head — `(defrelation :x \"…\" (:sub :fabric-boundary-from) [?x ?p] […])`.

   A perspective is any element; nothing marks it as one beyond being named here or as a claim's or
   a justification's `:perspective`. `fabric-boundary` is a boundary from every perspective, and
   from none. Owning a claim never declares either.")

(defrelation :fabric-boundary-from-floor
  "The floor of the open `fabric-boundary-from` head, as `fabric-boundary-floor`."
  (:sub :fabric-boundary-from)
  [?x ?p]
  [[?x :fabric/never-bounded ?p]])

(defrelation :fabric-inside
  "`?x` is in the interior of `?u`: reached from it by `contains`, inward, stopping at a declared
   boundary (`fabric-boundary`). Containment alone makes an interior: any element that contains
   something has one, whether or not it owns or answers for anything, and a part that owns claims
   of its own stays inside — ownership is not structure."
  [?x ?u]
  [(contains ?u ?x) (not (fabric-boundary ?x ?x))]
  [(fabric-inside ?y ?u) (contains ?y ?x) (not (fabric-boundary ?x ?x))])

(defrelation :fabric-in-interior
  "`?x` is in `interior(?u)` — the element itself, or inside it."
  [?x ?u]
  [(identity ?u ?i) (identity ?x ?i)]
  [(fabric-inside ?x ?u)])

;; ── perspectives (§9.3) ──────────────────────────────────────────────────────
;; An interior is relative to where it is seen from. X can be inside Y from one perspective and
;; stand alone from another: a boundary may be declared from a perspective (`fabric-boundary-from`),
;; and a claim or a justification may be read from one (`:perspective`). The relations above are the
;; interior under no perspective, which only a perspective-free boundary stops.

(defrelation :fabric-perspective-of
  "`?x` — a claim, a justification — is read from the perspective `?p`, one of its `:perspective`s."
  [?x ?p]
  [(perspective ?x ?y) (fabric-resolves ?y ?p)])

(defrelation :fabric-perspectival
  "`?x` is read from some perspective."
  [?x]
  [(fabric-perspective-of ?x ?p)])

(defrelation :fabric-perspective
  "`?p` is a perspective: something is read from it, or a boundary is declared from it. The domain
   every perspective-relative interior ranges over — empty, and those interiors with it, in a model
   that names none."
  [?p]
  [(fabric-perspective-of ?x ?p)]
  [(fabric-boundary-from ?x ?p)])

(defrelation :fabric-inside-from
  "`?x` is in the interior of `?u` seen from the perspective `?p`: reached from it by `contains`,
   inward, stopping at a boundary declared from `?p` or from every perspective. As
   `fabric-inside`, containment alone makes the interior. Each body is led by the perspective, so
   what a negation of it reaches is one interior per perspective."
  [?x ?u ?p]
  [(fabric-perspective ?p) (contains ?u ?x)
   (not (fabric-boundary ?x ?x)) (not (fabric-boundary-from ?x ?p))]
  [(fabric-inside-from ?y ?u ?p) (contains ?y ?x)
   (not (fabric-boundary ?x ?x)) (not (fabric-boundary-from ?x ?p))])

(defrelation :fabric-in-interior-from
  "`?x` is in `interior(?u)` seen from `?p` — the element itself, or inside it from there."
  [?x ?u ?p]
  [(fabric-perspective ?p) (identity ?u ?i) (identity ?x ?i)]
  [(fabric-inside-from ?x ?u ?p)])
