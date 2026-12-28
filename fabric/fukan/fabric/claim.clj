(ns fukan.fabric.claim
  "Fabric — `Claim`: a predicate applied to an element (fabric model v0.7 §5.2). The claim's TEXT
   is its docstring; its identity is its `:entity/id`, so rewording it moves its digest and not
   what points at it.

   - `:owner` — exactly one element, who answers for it. Optional: a claim with no owner is
     UNASSIGNED (§8.3), tolerated while a theory is formed and never wanted.
   - `:reads` — the footprint, what a verdict on it may read. Never a list of co-owners.
   - `:kind` — a guarantee (what the owner promises) or an assumption (what it relies on). A BARE
     claim — one of no statement type below — states it, and that is all it says of its type; a
     typed claim need not, and one that does agrees with its type.
   - `:source` — computed (a rule over the model answers it) or judged (a recorded verdict does).
   - `:perspective` — the elements it is read FROM, any number: it must hold from EACH, its owner's
     interior seen from there (`fabric-in-interior-from`). With none, it is read under no
     perspective: the interior only a perspective-free boundary stops.

   - `:instance-of` — the `Generic` this claim is one instance of, when it is one: the generic's
     statement, made of the one element the claim reads and is owned by.

   A claim's level is its owner's (the relation `fabric-level-of`).

   STATEMENT TYPES (doc/STACK.md §4–§5). `Claim` is the genus; four species say what kind of
   statement one is, and every relation over `(is ?c Claim)` reads them as claims:

   | species       | what it states                                         | met by                          |
   |---------------|--------------------------------------------------------|---------------------------------|
   | `Guarantee`   | what a made element does                               | holding, or a justification     |
   | `Rely`        | what an element needs from a neighbour                 | being discharged (or accepted)  |
   | `Assumption`  | a belief about the world, about a given element        | acceptance, while not broken    |
   | `Requirement` | what must come to hold (optative)                      | holding, or a justification     |

   A bare claim of kind `\"guarantee\"` reads as a guarantee and one of kind `\"assumption\"` as a
   rely — today's meaning, so a model written before the species reads as it did
   (`fabric-guarantee`, `fabric-rely`). `fabric-assumption` is what its owner NEEDS: a rely or a
   world assumption, which is what answers L9 and what a composition's parts may assume.

   COMPUTED claims are answered by two OPEN relations, `fabric-computed-holds` and `fabric-computed-fails`: a
   vocabulary adds a body for each claim its rules decide, by a derived relation feeding one of
   them — `(defrelation :x \"…\" (:sub :fabric-computed-holds) [?c ?c] […])`. A computed claim no body
   answers is neither held nor failed."
  (:require [clojure.string :as str]
            [fukan.canvas.core.structure :refer [defstructure defrelation]]
            [fukan.common.vocab.grouping]
            [fukan.cozo.query :as cq]
            [fukan.fabric.level]
            [fukan.fabric.produced]
            [fukan.fabric.generic :refer [Generic]]))

(def bracket-cite
  "The text a citation in brackets takes, as a regex: a lowercase name of two characters or more
   between square brackets. A malli form (`[:map`), a datalog clause (`[?n …]`), a one-letter
   vector and anything holding a space or a slash are none."
  "\\[[a-z][a-z0-9!?*-]*[a-z0-9!?*]\\]")

;; `(fabric-bracket-cite ?s)` in a law: whether the text `?s` holds a citation in brackets
(cq/register-predicate-port! 'fabric-bracket-cite [:text]
                             (fn [[s]] [(str "regex_matches(" s ", '" (str/replace bracket-cite "\\" "\\\\") "')") #{}])
                             {})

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

(defstructure ^:statement Claim
  "A predicate applied to an element: its docstring is the statement, `:owner` the element
   answering for it, `:reads` what a verdict may read, `:kind` and `:source` how it is meant and
   how it is answered."
  {:owner       [:? {:enclosing :fill} Any]
   :reads       [:+ {:enclosing :default} Any]
   :kind        [:? [:enum "guarantee" "assumption"]]
   :source      [:enum "computed" "judged"]
   :perspective [:* Any]
   :instance-of [:? Generic]}

  (law "a bare claim states its kind — a claim of no statement type is a guarantee or an assumption by its :kind alone"
    {:key :fabric/claim-kindless
     :offenders [?c]
     :where [(fabric-bare-claim ?c) (not-join [?c] [?c :val/kind ?k])]})

  (law "a typed claim's kind, where it states one, agrees with its type — a guarantee's is \"guarantee\", a rely's and an assumption's \"assumption\", and a requirement states none"
    {:key :fabric/species-kind-disagrees
     :offenders [?c]
     :rules [[(disagrees ?c) (is ?c ::Guarantee) [?c :val/kind ?k] [(not= ?k "guarantee")]]
             [(disagrees ?c) (is ?c ::Rely) [?c :val/kind ?k] [(not= ?k "assumption")]]
             [(disagrees ?c) (is ?c ::Assumption) [?c :val/kind ?k] [(not= ?k "assumption")]]
             [(disagrees ?c) (is ?c ::Requirement) [?c :val/kind ?k]]]
     :where [(disagrees ?c)]})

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
     ;; a claim's kind is optional since the statement types: an instance stating none is unlike
     ;; its generic, which always states one — and so is an instance of a statement type, since a
     ;; generic's instances are bare claims, typed by their kind alone
     :rules [[(differs ?c ?g) (is ?c ::Claim) [?c :val/kind ?a] [?g :val/kind ?b] (is ?g Generic) [(not= ?a ?b)]]
             [(differs ?c ?g) (is ?c ::Claim) [?c :val/source ?a] [?g :val/source ?b] (is ?g Generic) [(not= ?a ?b)]]
             [(differs ?c ?g) (fabric-instance-of ?c ?g) [?g :val/kind ?b] (is ?g Generic) (not-join [?c] (is ?c ::Claim) [?c :val/kind ?a])]
             [(differs ?c ?g) (fabric-instance-of ?c ?g) (fabric-typed-claim ?c)]]
     :where [(fabric-instance-of ?c ?g) (differs ?c ?g)]})

  (law "an instance comes from its generic's selection — the instantiation pass — and from nowhere else"
    {:key :fabric/instance-not-produced
     :offenders [?c]
     :where [(fabric-instance-of ?c ?g) (not [?c :val/plane "instances"])]})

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
     :where [(is ?c ::Claim) (outside ?c ?n)]})

  (law "L-low — a claim whose reads all lie at or below one element strictly inside its owner's interior is owned by that element"
    {:key :fabric/lower-owner
     :offenders [?c ?e]
     :where [(is ?c ::Claim) (fabric-lower-owner ?c ?e)]})

  (law "a docstring carries no weight — no authored element's docstring cites a claim in brackets; what must hold is a clause, a law or a Decision"
    {:scope :global
     :key :fabric/docstring-cites
     :offenders [?n]
     ;; a digest with its docstring beside its own is stored for exactly the nodes whose docstring is
     ;; no part of their content, so a statement of any vocabulary is left out without naming one: a
     ;; citation there is a premise left unsaid — a reading's to list (`:cited-premises`)
     :where [(design ?n) (digest-with-doc ?n ?w) [?n :entity/doc ?d] [(fabric-bracket-cite ?d)]]}))

;; ── statement types: the species of `Claim` (doc/STACK.md §4) ────────────────

(defstructure Guarantee
  "What a made element does: its owner promises it, and it is met by holding or by an argument
   that is. The docstring is the statement."
  {}
  (sub Claim))

(defstructure Rely
  "What an element needs from a neighbour. It is met by an argument: a DISCHARGE from the
   guarantees of the neighbour it reads, a composition by a whole holding both, or a grounding in
   world assumptions; acceptance meets it too, but a rely met only so is flagged
   (`:accepted-relies`), since a rely should be discharged. Its owner's fulfilments may rest on it."
  {}
  (sub Claim))

(defstructure Assumption
  "A belief about the world, about an element that is GIVEN rather than made. It is met by being
   accepted, never proven, and only while it is not BROKEN: `:watch` says how one would know it
   broke, and failing truth evidence on it is that watch tripping. An obligation passed down from
   one is a guarantee the realizer owes (STACK.md §5): acceptance never meets it."
  {:criticality [:enum "low" "medium" "high"]
   :watch       [:? :string]}
  (sub Claim))

(defstructure Requirement
  "What must come to hold — optative, owed to a `:stakeholder`. `:fit` is how one would tell it
   holds (a requirement without one is not ready to accept, a flag); `:characteristic` is the
   ISO/IEC 25010:2023 quality characteristic it is about. Met by holding or by an argument that is
   — a refinement into narrower requirements, say."
  {:stakeholder    [:? Any]
   :priority       [:? [:enum "must" "should" "could"]]
   :fit            [:? :string]
   :characteristic [:enum "functional-suitability" "performance-efficiency" "compatibility"
                    "interaction-capability" "reliability" "security" "maintainability"
                    "flexibility" "safety"]}
  (sub Claim))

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

(defrelation :fabric-typed-claim
  "`?c` is a claim of one of the four statement types."
  [?c]
  [(is ?c ::Guarantee)]
  [(is ?c ::Rely)]
  [(is ?c ::Assumption)]
  [(is ?c ::Requirement)])

(defrelation :fabric-bare-claim
  "`?c` is a claim of no statement type — typed by its `:kind` alone, as every claim was before
   the types."
  [?c]
  [(is ?c ::Claim) (not (fabric-typed-claim ?c))])

(defrelation :fabric-guarantee
  "`?c` is a guarantee — what its owner promises: a `Guarantee`, or a bare claim of kind
   \"guarantee\"."
  [?c]
  [(is ?c ::Guarantee)]
  [(fabric-bare-claim ?c) [?c :val/kind "guarantee"] (is ?c ::Claim)])

(defrelation :fabric-rely
  "`?c` is a rely — what its owner needs from a neighbour: a `Rely`, or a bare claim of kind
   \"assumption\" (what every assumption meant before the statement types)."
  [?c]
  [(is ?c ::Rely)]
  [(fabric-bare-claim ?c) [?c :val/kind "assumption"] (is ?c ::Claim)])

(defrelation :fabric-world-assumption
  "`?c` is a world assumption — a belief about a given element, met by acceptance alone."
  [?c]
  [(is ?c ::Assumption)])

(defrelation :fabric-requirement
  "`?c` is a requirement — what must come to hold."
  [?c]
  [(is ?c ::Requirement)])

(defrelation :fabric-assumption
  "`?c` is an assumption — what its owner relies on from outside itself: a rely, or a world
   assumption."
  [?c]
  [(fabric-rely ?c)]
  [(fabric-world-assumption ?c)])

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

;; ── the lowest owner (L-low) ─────────────────────────────────────────────────
;; A claim answers to the lowest element that guarantees it. When everything a claim reads lies in
;; one part of its owner, the part guarantees it and the owner does not: the claim belongs on the
;; part. A claim about how a part relates to its whole reads the whole too, and is left where it is.
;; Nothing here asks what is a unit: who owns what elsewhere never changes what a claim must do.

(defrelation :fabric-interior-row
  "`?x` is inside `?u` (`fabric-inside`), as a MEASURE: `?n` is always 1. The aggregate head is
   what matters: Cozo evaluates an ordinary rule under its caller's bindings, and
   `fabric-lower-candidate` binds the element, so the interior's recursion re-ran per element —
   17 s on nido for L-low's candidates, 2 s reading this measure, which Cozo derives once."
  [?x ?u (count ?u)]
  [(fabric-inside ?x ?u)])

(defrelation :fabric-interior-row-from
  "`?x` is inside `?u` seen from the perspective `?p` (`fabric-inside-from`), as a measure, for the
   reason `fabric-interior-row` is one."
  [?x ?u ?p (count ?u)]
  [(fabric-inside-from ?x ?u ?p)])

(defrelation :fabric-lower-reach
  "`?e` is one of the claim `?c`'s reads, or contains one, and is not `?c`'s owner `?u`."
  [?c ?e ?u]
  [(fabric-claim-owner ?c ?u) (fabric-claim-reads ?c ?e) [(not= ?e ?u)]]
  [(fabric-claim-owner ?c ?u) (fabric-claim-reads ?c ?n) (contains+ ?e ?n) [(not= ?e ?u)]])

(defrelation :fabric-lower-outside-from
  "Seen from one of the claim `?c`'s perspectives, `?e` is not inside `?c`'s owner `?u`."
  [?c ?e ?u]
  [(fabric-lower-reach ?c ?e ?u) (fabric-perspective-of ?c ?p)
   (not-join [?e ?u ?p] (fabric-interior-row-from ?e ?u ?p ?k))])

(defrelation :fabric-lower-candidate
  "`?e`, strictly inside the interior of the owner of the claim `?c`, is one of `?c`'s reads or
   contains one. A claim read from perspectives is read from EACH of them: `?e` must be inside its
   owner from every one."
  [?c ?e]
  [(fabric-claim-owner ?c ?u) (not (fabric-perspectival ?c)) (fabric-claim-reads ?c ?e)
   (fabric-interior-row ?e ?u ?k)]
  [(fabric-claim-owner ?c ?u) (not (fabric-perspectival ?c)) (fabric-claim-reads ?c ?n) (contains+ ?e ?n)
   (fabric-interior-row ?e ?u ?k)]
  [(fabric-lower-reach ?c ?e ?u) (fabric-perspectival ?c) (not (fabric-lower-outside-from ?c ?e ?u))])

(defrelation :fabric-read-escapes
  "Some read of the claim `?c` is neither the candidate `?e` nor below it."
  [?c ?e]
  [(fabric-lower-candidate ?c ?e) (fabric-claim-reads ?c ?m) [(not= ?m ?e)] (not (contains+ ?e ?m))])

(defrelation :fabric-lower-owner-at
  "Every read of the claim `?c` is `?e` or lies below it, and `?e` is strictly inside the interior
   of `?c`'s owner."
  [?c ?e]
  [(fabric-lower-candidate ?c ?e) (not (fabric-read-escapes ?c ?e))])

(defrelation :fabric-lower-owner
  "`?e` is the LOWEST element the claim `?c` could be owned by instead of its owner
   (`fabric-lower-owner-at`, with no such element below it) — what L-low names. A claim reading one
   operation's step alone belongs on the step, not on the operation above it."
  [?c ?e]
  [(fabric-lower-owner-at ?c ?e) (not-join [?c ?e] (fabric-lower-owner-at ?c ?d) (contains+ ?e ?d))])
