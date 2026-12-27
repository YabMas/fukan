(ns fukan.fabric.calculus
  "Fabric — the CALCULUS (fabric model v0.7 §9.5, cut to phase 2): which nodes are live, due or
   moot, and which of the due are root causes. Every relation here is a closed derived relation —
   definitional, nothing stored.

   A NODE is a claim (one column, its eid) or an obligation (two columns, `?l ?c` — see
   `fukan.fabric.realizes`). Each status therefore comes in a claim spelling and an `-ob`
   spelling; justifications, rebuttals and elements, which are single eids too, share the claim
   spellings where §9.5 gives them a status (`holds`, `met`, `wanted`, `undisputed`).

   STRATIFICATION (§9.5): the ledger readings — `valid`, `latest`, `holds`, `accepted`,
   `cleared`, `open`, `rebutted`/`disputed` (whose negations are `unrebutted`/`undisputed`) —
   read no `wanted` or `met`. `wanted` and `met` are each positive in themselves (`wanted` with
   `wanted-ob`, which it reaches through a premise of a fulfilment). `due`, `moot`,
   `waiting`, `rootcause` and the unit statuses sit above both.

   COST. Evidence is the largest sort the tier holds, so every rule over the ledger leads with the
   record's subject string (`[?e :val/subject ?s]`), which a caller binds. What a negation reaches
   is evaluated over its whole domain (fukan's CLAUDE.md, the `signature-differs` case), so each
   relation reached through one relates records of ONE subject only — `later` pairs evidence on
   the same subject and aspect, never across subjects.

   FORM is judged apart from truth (§5.2): only `:truth` evidence feeds `holds`. A claim whose
   latest valid `:form` evidence fails is COMPOUND: never met, so never live, and a root cause by
   its form. A claim with no valid form evidence is UNFORMED — a flag, not a status.

   NAMES. A relation name is global: every vocabulary loaded beside the fabric shares one
   namespace of them, and a slot of the same name refuses the build. So every relation the tier
   defines, here and in its sorts, is named under one prefix, `fabric-` (`fabric-met`,
   `fabric-due`). The docstrings below use §9.5's short names; `relation` turns one into the name
   a query calls."
  (:require [fukan.canvas.core.structure :refer [defrelation]]
            [fukan.fabric.level]
            [fukan.fabric.generic]
            [fukan.fabric.claim :refer [Claim Rely Requirement]]
            [fukan.fabric.realizes :refer [Realizes]]
            [fukan.fabric.justification :refer [Justification]]
            [fukan.fabric.ledger :refer [Evidence Rebuttal Acceptance TraceEntry]]))

;; ── names ────────────────────────────────────────────────────────────────────

(def ^:private prefix "fabric-")

(defn ^{:malli/schema [:=> [:cat [:or :symbol :keyword :string]] :symbol]}
  relation
  "The rule symbol a query calls for the tier relation §9.5 names `short` (`'due` → `fabric-due`)."
  [short]
  (symbol (str prefix (name short))))

;; ── validity: a record is good until something in its trace moves ────────────

(defrelation :fabric-digest-current
  "`?d` is a digest the node `?n` has now: its own, or — for a node whose own digest leaves its
   docstring out — its digest WITH the docstring, which a record traced before docstrings left
   digests names (doc/STACK.md §10). That one covers strictly more than the node's own, so a
   record traced at it read exactly what the node holds now: it is as current as one traced at
   the node's own digest, and nothing need be judged again because docstrings stopped counting.
   Or the digest it had before its source digest took in more of its source (`digest-before`): a
   record traced there read less than a digest covers now, and all it read still stands."
  [?n ?d]
  [(digest ?n ?d)]
  [(digest-with-doc ?n ?d)]
  [(digest-before ?n ?d)])

(defrelation :fabric-trace-current
  "The node named `?i` exists and still has the digest `?d` (`fabric-digest-current`)."
  [?i ?d]
  [(identity ?n ?i) (fabric-digest-current ?n ?d)])

(defrelation :fabric-stale
  "Some entry of the evidence `?e`'s trace names a node that is gone or has moved."
  [?e]
  [(is ?e Evidence) (traces ?e ?t) (is ?t TraceEntry) [?t :val/of ?i] [?t :val/digest ?d] (not (fabric-trace-current ?i ?d))])

(defrelation :fabric-valid
  "`valid(e)` — every entry of `?e`'s trace is current."
  [?e]
  [(is ?e Evidence) (not (fabric-stale ?e))])

;; ── latest: the newest valid evidence decides ────────────────────────────────

(defrelation :fabric-evidence-on
  "Valid evidence `?e` on the subject `?s`, aspect `?a`, at `?t`, with id `?i`."
  [?s ?a ?e ?t ?i]
  [[?e :val/subject ?s] (is ?e Evidence) [?e :val/aspect ?a] (fabric-valid ?e) [?e :val/at ?t]
   (identity ?e ?i)])

(defrelation :fabric-later
  "Some valid evidence on `?e`'s subject and aspect is later than `?e`: a greater `:at`, or the
   same `:at` and a greater id."
  [?e]
  [(fabric-evidence-on ?s ?a ?e ?t ?i) (fabric-evidence-on ?s ?a ?f ?u ?j) [(> ?u ?t)]]
  [(fabric-evidence-on ?s ?a ?e ?t ?i) (fabric-evidence-on ?s ?a ?f ?u ?j) [(= ?u ?t)] [(> ?j ?i)]])

(defrelation :fabric-latest
  "`latest(s, e)` — `?e` is the newest valid evidence on subject `?s`, aspect `?a`."
  [?s ?a ?e]
  [(fabric-evidence-on ?s ?a ?e ?t ?i) (not (fabric-later ?e))])

(defrelation :fabric-holds
  "`holds(x)` — a computed claim whose rule answers holds, or a node (claim, justification,
   rebuttal) whose latest valid truth evidence holds."
  [?x]
  [(fabric-computed-holds ?x ?x)]
  [(fabric-latest ?s "truth" ?e) [?e :val/verdict "holds"] (is ?e Evidence) (identity ?x ?s)])

(defrelation :fabric-holds-ob
  "`holds(ω)` — the latest valid truth evidence on ω(`?l`, `?c`) holds."
  [?l ?c]
  [(fabric-latest ?s "truth" ?e) [?e :val/verdict "holds"] (is ?e Evidence) [?e :val/subject-link ?li]
   [?e :val/subject-claim ?ci] (identity ?l ?li) (identity ?c ?ci)])

(defrelation :fabric-compound
  "The claim `?c` is compound: its latest valid form evidence fails (§5.2) — or, an instance, its
   generic's does. Every instance of a generic has the generic's statement, so its form is judged
   once, on the generic."
  [?c]
  [(is ?c Claim) (identity ?c ?s) (fabric-latest ?s "form" ?e) [?e :val/verdict "fails"] (is ?e Evidence)]
  [(fabric-instance-of ?c ?g) (identity ?g ?s) (fabric-latest ?s "form" ?e) [?e :val/verdict "fails"] (is ?e Evidence)])

(defrelation :fabric-formed
  "The claim `?c` has valid form evidence — or, an instance, its generic has."
  [?c]
  [(is ?c Claim) (identity ?c ?s) (fabric-latest ?s "form" ?e)]
  [(fabric-instance-of ?c ?g) (identity ?g ?s) (fabric-latest ?s "form" ?e)])

;; ── acceptance, rebuttal, dispute ────────────────────────────────────────────

(defrelation :fabric-accepted
  "`accepted(x)` — a person accepted `?x` at the digest it has now."
  [?x]
  [(is ?a Acceptance) [?a :val/of ?i] [?a :val/read ?d] (identity ?x ?i) (fabric-digest-current ?x ?d)])

(defrelation :fabric-accepted-ob
  "`accepted(ω)` — accepted at the digests its link and claim have now."
  [?l ?c]
  [(is ?a Acceptance) [?a :val/of-link ?li] [?a :val/of-claim ?ci] [?a :val/read-link ?dl]
   [?a :val/read-claim ?dc] (identity ?l ?li) (fabric-digest-current ?l ?dl) (identity ?c ?ci)
   (fabric-digest-current ?c ?dc)])

(defrelation :fabric-cleared
  "`cleared(ρ)` — the rebuttal `?r` was accepted, or newer evidence on it fails."
  [?r]
  [(is ?r Rebuttal) (fabric-accepted ?r)]
  [(is ?r Rebuttal) (identity ?r ?s) [?r :val/at ?tr] (fabric-latest ?s "truth" ?e)
   [?e :val/verdict "fails"] (is ?e Evidence) [?e :val/at ?te] [(> ?te ?tr)]])

(defrelation :fabric-open
  "`open(ρ)` — the rebuttal `?r` is not cleared."
  [?r]
  [(is ?r Rebuttal) (not (fabric-cleared ?r))])

(defrelation :fabric-rebutted
  "`¬unrebutted(x)` — an open rebuttal at truth aims at `?x`, or `?x` is a computed claim whose
   rule answers fails."
  [?x]
  [(fabric-open ?r) [?r :val/against "truth"] (is ?r Rebuttal) [?r :val/aim ?i] (identity ?x ?i)]
  [(fabric-computed-fails ?x ?x)])

(defrelation :fabric-rebutted-ob
  "`¬unrebutted(ω)` — an open rebuttal at truth aims at ω(`?l`, `?c`)."
  [?l ?c]
  [(fabric-open ?r) [?r :val/against "truth"] (is ?r Rebuttal) [?r :val/aim-link ?li] [?r :val/aim-claim ?ci]
   (identity ?l ?li) (identity ?c ?ci)])

(defrelation :fabric-disputed
  "`¬undisputed(x)` — an open rebuttal at demand aims at `?x`."
  [?x]
  [(fabric-open ?r) [?r :val/against "demand"] (is ?r Rebuttal) [?r :val/aim ?i] (identity ?x ?i)])

(defrelation :fabric-disputed-ob
  "`¬undisputed(ω)` — an open rebuttal at demand aims at ω(`?l`, `?c`)."
  [?l ?c]
  [(fabric-open ?r) [?r :val/against "demand"] (is ?r Rebuttal) [?r :val/aim-link ?li] [?r :val/aim-claim ?ci]
   (identity ?l ?li) (identity ?c ?ci)])

;; ── wanted: down the ladder and into parts (§8.3) ────────────────────────────

(defrelation :fabric-contained
  "Some whole contains `?e`."
  [?e]
  [(contains ?w ?e)])

(defrelation :fabric-root
  "`root(e)` — an element of the top level with nothing above it: it realizes nothing and nothing
   contains it."
  [?e]
  [(fabric-top-level ?l) (fabric-level-of ?e ?l) (not-join [?e] (fabric-realizes-link ?e ?y)) (not (fabric-contained ?e))])

(defrelation :fabric-wanted
  "`wanted(x)` for an element or a claim: undisputed, and a root, or realizing something wanted,
   or part of something wanted — or, for a claim, owned by something wanted, an instance of a
   generic whose holder is wanted, or a PREMISE of an argument for something wanted (a wanted
   claim, or a wanted obligation). The instance rule is what makes a generic's instances owed
   wherever the generic is, though the elements they are about are wanted by nothing else.

   The premise rule is what makes an argument's support owed wherever its conclusion is, whatever
   its form and whoever owns the premise: a neighbour's guarantee discharging a wanted rely is
   wanted though nothing wants the neighbour, and so is a premise of that guarantee's own
   argument, transitively. It asks for every premise of every argument for a wanted target, even
   when another argument, or the target's own evidence, already meets it. A premise of an
   argument whose target is not wanted gains nothing from it: it stays moot unless something else
   wants it. A premise with no owner gains nothing either: it is UNASSIGNED, never wanted, and
   answers to its own flag. Recursion through `wanted-ob` stays positive, so `wanted` is one
   stratum still."
  [?x]
  [(fabric-root ?x) (not (fabric-disputed ?x))]
  [(fabric-realizes-link ?x ?y) (fabric-wanted ?y) (not (fabric-disputed ?x))]
  [(contains ?w ?x) (fabric-wanted ?w) (not (fabric-disputed ?x))]
  [(fabric-claim-owner ?x ?o) (fabric-wanted ?o) (not (fabric-disputed ?x))]
  [(fabric-instance-of ?x ?g) (fabric-generic-holder ?g ?p) (fabric-wanted ?p) (not (fabric-disputed ?x))]
  [(fabric-premise ?j ?i ?x) (fabric-claim-owner ?x ?u) (target ?j ?t) (fabric-wanted ?t) (not (fabric-disputed ?x))]
  [(fabric-premise ?j ?i ?x) (fabric-claim-owner ?x ?u) (target ?j ?o) (fabric-names-obligation ?o ?l ?c)
   (fabric-wanted-ob ?l ?c) (not (fabric-disputed ?x))])

(defrelation :fabric-wanted-ob
  "`wanted(ω)` — ω(`?l`, `?c`) exists (a formal link not cancelling it), its link and it are
   undisputed, and the claim it came from is wanted."
  [?l ?c]
  [(fabric-obligation ?l ?c) (fabric-wanted ?c) (not (fabric-disputed ?l)) (not (fabric-disputed-ob ?l ?c))])

;; ── met: out of parts, through justifications (§8.1) ─────────────────────────

(defrelation :fabric-met-through
  "Every premise of `?j` up to position `?i` is met — the walk along the premise order."
  [?j ?i]
  [(fabric-premise-first ?j ?i ?p) (fabric-met ?p)]
  [(fabric-met-through ?j ?h) (fabric-premise-next ?j ?h ?i) (fabric-premise ?j ?i ?p) (fabric-met ?p)])

(defrelation :fabric-broken
  "The world assumption `?x` is BROKEN: its latest valid truth evidence fails — its watch tripped.
   An assumption is accepted, never proven; evidence on it can only say it no longer holds."
  [?x]
  [(fabric-world-assumption ?x) (identity ?x ?s) (fabric-latest ?s "truth" ?e) [?e :val/verdict "fails"] (is ?e Evidence)])

(defrelation :fabric-met
  "`met(x)` for a justification or a claim.

   A justification: its own verdict holds, it is unrebutted, and every premise is met.
   A guarantee or a requirement: unrebutted, not compound, and it holds or a justification for it
   is met.
   A rely: unrebutted, not compound, and a justification for it is met or a person accepted it.
   A world assumption: unrebutted, not compound, accepted at its current digest and not broken —
   never by a justification."
  [?x]
  [(is ?x Justification) (fabric-holds ?x) (not (fabric-rebutted ?x)) (not (fabric-premised ?x))]
  [(is ?x Justification) (fabric-holds ?x) (not (fabric-rebutted ?x)) (fabric-premise-last ?x ?i) (fabric-met-through ?x ?i)]
  [(fabric-guarantee ?x) (fabric-holds ?x) (not (fabric-rebutted ?x)) (not (fabric-compound ?x))]
  [(fabric-guarantee ?x) (fabric-justified ?x) (not (fabric-rebutted ?x)) (not (fabric-compound ?x))]
  [(fabric-requirement ?x) (fabric-holds ?x) (not (fabric-rebutted ?x)) (not (fabric-compound ?x))]
  [(fabric-requirement ?x) (fabric-justified ?x) (not (fabric-rebutted ?x)) (not (fabric-compound ?x))]
  [(fabric-rely ?x) (fabric-justified ?x) (not (fabric-rebutted ?x)) (not (fabric-compound ?x))]
  [(fabric-rely ?x) (fabric-accepted ?x) (not (fabric-rebutted ?x)) (not (fabric-compound ?x))]
  [(fabric-world-assumption ?x) (fabric-accepted ?x) (not (fabric-rebutted ?x)) (not (fabric-compound ?x))
   (not (fabric-broken ?x))])

(defrelation :fabric-justified
  "`justified(ν)` for a claim: some justification targeting it is met."
  [?c]
  [(target ?j ?c) (is ?j Justification) (fabric-met ?j)])

(defrelation :fabric-justified-ob
  "`justified(ω)` — some justification targeting ω(`?l`, `?c`) is met."
  [?l ?c]
  [(target ?j ?o) (is ?j Justification) (fabric-names-obligation ?o ?l ?c) (fabric-met ?j)])

(defrelation :fabric-owed
  "An obligation passed down from the claim `?c` is OWED by the realizer — met by holding or by an
   argument, never by acceptance: `?c` is a guarantee, a requirement, or a world assumption. A
   belief about an element given at one level and realized below is something the realizer must
   guarantee (doc/STACK.md §5: given above, made below)."
  [?c]
  [(fabric-guarantee ?c)]
  [(fabric-requirement ?c)]
  [(fabric-world-assumption ?c)])

(defrelation :fabric-met-ob
  "`met(ω)`: unrebutted, and — for an obligation from a guarantee, a requirement or a world
   assumption (`owed`) — it holds or is justified; from a rely, it is justified or accepted.
   (Adoption and permission are out of this phase.)"
  [?l ?c]
  [(fabric-obligation ?l ?c) (fabric-owed ?c) (fabric-holds-ob ?l ?c) (not (fabric-rebutted-ob ?l ?c))]
  [(fabric-obligation ?l ?c) (fabric-owed ?c) (fabric-justified-ob ?l ?c) (not (fabric-rebutted-ob ?l ?c))]
  [(fabric-obligation ?l ?c) (fabric-rely ?c) (fabric-justified-ob ?l ?c) (not (fabric-rebutted-ob ?l ?c))]
  [(fabric-obligation ?l ?c) (fabric-rely ?c) (fabric-accepted-ob ?l ?c) (not (fabric-rebutted-ob ?l ?c))])

;; ── statuses (§8.3) ──────────────────────────────────────────────────────────

(defrelation :fabric-unassigned
  "A claim with no owner: never wanted, so never live or due.

   Read through the CO-LOAD UNION `(Claim ?c)` — any sort named `Claim` — so a project whose own
   claim sort predates the fabric's (nido's `canvas.vocab.claim/Claim`) reads as holding that many
   unassigned claims until it migrates them, rather than as holding none."
  [?c]
  [(Claim ?c) (not-join [?c] (fabric-claim-owner ?c ?u))])

(defrelation :fabric-live
  "A claim wanted and met — certified."
  [?c]
  [(is ?c Claim) (fabric-wanted ?c) (fabric-met ?c)])

(defrelation :fabric-due
  "A claim wanted and not met — work is needed."
  [?c]
  [(is ?c Claim) (fabric-wanted ?c) (not (fabric-met ?c))])

(defrelation :fabric-moot
  "An owned claim no longer wanted — its why has moved."
  [?c]
  [(fabric-claim-owner ?c ?u) (not (fabric-wanted ?c))])

(defrelation :fabric-live-ob "An obligation wanted and met." [?l ?c] [(fabric-wanted-ob ?l ?c) (fabric-met-ob ?l ?c)])
(defrelation :fabric-due-ob "An obligation wanted and not met." [?l ?c] [(fabric-wanted-ob ?l ?c) (not (fabric-met-ob ?l ?c))])
(defrelation :fabric-moot-ob "An obligation its link passes down that is no longer wanted." [?l ?c] [(fabric-obligation ?l ?c) (not (fabric-wanted-ob ?l ?c))])

;; ── blame (§8.5) ─────────────────────────────────────────────────────────────

(defrelation :fabric-waiting
  "A justification for the claim `?c` is otherwise sound — it holds and is unrebutted — but a
   premise is not met."
  [?c]
  [(target ?j ?c) (is ?j Justification) (fabric-holds ?j) (not (fabric-rebutted ?j)) (fabric-premise ?j ?i ?p)
   (not (fabric-met ?p))])

(defrelation :fabric-waiting-ob
  "As `waiting`, for ω(`?l`, `?c`)."
  [?l ?c]
  [(target ?j ?o) (is ?j Justification) (fabric-names-obligation ?o ?l ?c) (fabric-holds ?j) (not (fabric-rebutted ?j))
   (fabric-premise ?j ?i ?p) (not (fabric-met ?p))])

(defrelation :fabric-rootcause
  "A due claim whose failure is its own: no justification for it is merely waiting on a premise —
   or it is compound, whose cause is its form whatever its support."
  [?c]
  [(fabric-due ?c) (not (fabric-waiting ?c))]
  [(fabric-due ?c) (fabric-compound ?c)])

(defrelation :fabric-rootcause-ob
  "A due obligation no justification for it is merely waiting."
  [?l ?c]
  [(fabric-due-ob ?l ?c) (not (fabric-waiting-ob ?l ?c))])

(defrelation :fabric-answerable
  "The unit `?u` must answer the rebuttal `?r`: it owns what `?r` aims at, or is the lower end of a
   link `?r` aims at, or is what `?r` aims at."
  [?r ?u]
  [(is ?r Rebuttal) [?r :val/aim ?i] (identity ?x ?i) (fabric-claim-owner ?x ?u)]
  [(is ?r Rebuttal) [?r :val/aim ?i] (identity ?x ?i) (fabric-justification-owner ?x ?u)]
  [(is ?r Rebuttal) [?r :val/aim ?i] (identity ?x ?i) (fabric-realizes-ends ?x ?u ?y)]
  [(is ?r Rebuttal) [?r :val/aim ?i] (identity ?u ?i) (fabric-unit ?u)]
  [(is ?r Rebuttal) [?r :val/aim-link ?li] [?r :val/aim-claim ?ci] (identity ?l ?li)
   (identity ?c ?ci) (fabric-obligation-owner ?l ?c ?u)])

(defrelation :fabric-activated
  "The unit `?u` owns a root cause, or must answer an open rebuttal."
  [?u]
  [(fabric-rootcause ?c) (fabric-claim-owner ?c ?u)]
  [(fabric-rootcause-ob ?l ?c) (fabric-obligation-owner ?l ?c ?u)]
  [(fabric-open ?r) (fabric-answerable ?r ?u)])

(defrelation :fabric-owns-due
  "The unit `?u` owns something due."
  [?u]
  [(fabric-due ?c) (fabric-claim-owner ?c ?u)]
  [(fabric-due-ob ?l ?c) (fabric-obligation-owner ?l ?c ?u)])

(defrelation :fabric-exposed
  "The unit `?u` owns only consequences: something due, and no root cause."
  [?u]
  [(fabric-owns-due ?u) (not (fabric-activated ?u))])

(defrelation :fabric-reoriented
  "The unit `?u` owns something moot."
  [?u]
  [(fabric-moot ?c) (fabric-claim-owner ?c ?u)]
  [(fabric-moot-ob ?l ?c) (fabric-obligation-owner ?l ?c ?u)])

;; ── flags: readings the verb reports, never laws in this phase ───────────────

(defrelation :fabric-has-above
  "`?u` is below something: it realizes an element, or a whole contains it."
  [?u]
  [(fabric-realizes-link ?u ?y)]
  [(fabric-contained ?u)])

(defrelation :fabric-serves
  "The guarantee `?g` is a premise, directly or through justifications, of an obligation its owner
   carries or of a guarantee of the whole containing its owner (L10)."
  [?g]
  [(fabric-premise ?j ?i ?g) (target ?j ?o) (fabric-names-obligation ?o ?l ?c) (fabric-claim-owner ?g ?u)
   (fabric-obligation-owner ?l ?c ?u)]
  [(fabric-premise ?j ?i ?g) (target ?j ?t) (fabric-guarantee ?t) (fabric-claim-owner ?g ?u) (fabric-claim-owner ?t ?w)
   (contains ?w ?u)]
  [(fabric-premise ?j ?i ?g) (target ?j ?t) (fabric-serves ?t)])

(defrelation :fabric-serves-obligation
  "The claim `?g` is a premise, directly or through the justifications it supports, of the argument
   for the obligation ω(`?l`, `?c`): what a harness asks about when one obligation is its concern."
  [?g ?l ?c]
  [(fabric-premise ?j ?i ?g) (target ?j ?o) (fabric-names-obligation ?o ?l ?c)]
  [(fabric-premise ?j ?i ?g) (target ?j ?t) (fabric-serves-obligation ?t ?l ?c)])

(defrelation :fabric-irrelevant
  "L10 — a guarantee below the top that serves nothing."
  [?g]
  [(fabric-guarantee ?g) (fabric-claim-owner ?g ?u) (fabric-has-above ?u) (fabric-level-of ?u ?l)
   (not (fabric-top-level ?l)) (not (fabric-serves ?g))])

(defrelation :fabric-orphan
  "A ledger record whose subject, aim or acceptance target names nothing in the model."
  [?r]
  [(is ?r Evidence) [?r :val/subject ?s] (not-join [?s] (identity ?n ?s))
   (not-join [?r] [?r :val/subject-link ?li] [?r :val/subject-claim ?ci] (identity ?l ?li)
             (identity ?c ?ci))]
  [(is ?r Rebuttal) [?r :val/aim ?s] (not-join [?s] (identity ?n ?s))
   (not-join [?r] [?r :val/aim-link ?li] [?r :val/aim-claim ?ci] (identity ?l ?li)
             (identity ?c ?ci))]
  [(is ?r Acceptance) [?r :val/of ?s] (not-join [?s] (identity ?n ?s))
   (not-join [?r] [?r :val/of-link ?li] [?r :val/of-claim ?ci] (identity ?l ?li)
             (identity ?c ?ci))])

(defrelation :fabric-itemized
  "The code `?n`'s parts are accounted for one by one: some part of it realizes an element of the
   design (a namespace whose API the design names operation by operation)."
  [?n]
  [(contains ?n ?g) (fabric-realizes-link ?g ?y)])

(defrelation :fabric-unaccounted
  "A public function of an itemized namespace that realizes nothing: code the design does not
   account for — declare it, or make it private."
  [?f]
  [(fabric-itemized ?n) (contains ?n ?f) [?f :val/private false] (is ?f :fukan.common.extraction.clojure.operation/Fn) (not-join [?f] (fabric-realizes-link ?f ?y))])

(defrelation :fabric-refined
  "The requirement `?c` is the target of a refinement."
  [?c]
  [(target ?j ?c) (is ?j Justification) [?j :val/form "refinement"]])

(defrelation :fabric-passed-down
  "Some formal link passes the claim `?c` down as an obligation."
  [?c]
  [(fabric-obligation ?l ?c)])

(defrelation :fabric-unallocated
  "A wanted requirement neither refined into narrower ones nor passed down by any formal link:
   nothing below it answers for it yet."
  [?c]
  [(fabric-requirement ?c) (fabric-wanted ?c) (not (fabric-refined ?c)) (not (fabric-passed-down ?c))])

(defrelation :fabric-accepted-rely
  "A `Rely` met only by acceptance — no justification for it is met. A rely should be discharged,
   so this is a smell, not a failure. A bare claim of kind \"assumption\" — a rely by today's
   reading — is never listed: before the statement types, acceptance was how an assumption was
   meant to be met."
  [?c]
  [(is ?c Rely) (fabric-met ?c) (not (fabric-justified ?c))])

(defrelation :fabric-unfit
  "A requirement that states no `:fit` — how one would tell it holds — is not ready to accept."
  [?c]
  [(fabric-requirement ?c) (is ?c Requirement) (not-join [?c] [?c :val/fit ?f])])

(defrelation :fabric-computed-unanswered
  "A computed claim no rule answers — neither held nor failed."
  [?c]
  [(is ?c Claim) [?c :val/source "computed"] (not-join [?c] (fabric-computed-holds ?c ?c)) (not-join [?c] (fabric-computed-fails ?c ?c))])
