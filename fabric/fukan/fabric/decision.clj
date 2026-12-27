(ns fukan.fabric.decision
  "Fabric — `Decision`: a choice made, and kept (doc/STACK.md §7). It is not a claim: nothing is met
   or due of a decision itself. It answers a `:question`, names what it `:chose` and what it
   `:declined` and why, the requirements it was judged by (`:criteria`), the world assumptions it
   rests on (`:bets`), and what it brought into the design — claims or elements (`:introduces`).
   A later decision on the same question `:supersedes` it.

   One decision STANDS per question: a decision no other supersedes stands, and two standing on one
   question are a law's offenders. Supersession stays on its question and never cycles.

   The READINGS sit a stratum above `met` and `due`, and nothing in the calculus reads them:

   - `fabric-superseded d` — some decision supersedes `d`; one that is not STANDS (`fabric-standing`);
   - `fabric-decision-due d` — `d` stands, and something it introduced is due: a claim due, or an
     element owning something due;
   - `fabric-decision-revisit d a` — `d` stands, and `a`, a world assumption it bets on, is not met:
     unaccepted, broken or rebutted. The decision should be looked at again;
   - `fabric-retired c` — `c` was introduced by a superseded decision and by no standing one: it is
     left over from a choice no longer made, and should be removed or rehomed."
  (:require [fukan.canvas.core.structure :refer [defstructure defrelation]]
            [fukan.fabric.produced]
            [fukan.fabric.claim :refer [Requirement Assumption]]))

(defstructure ^:value Declined
  "An option a decision did not take, and why."
  {:option :string
   :why    :string})

(defstructure Decision
  "A choice: the docstring states it; `:question` is what it answers, `:chosen` what it chose."
  {:question   :string
   :chosen     :string
   :declined   [:* Declined]
   :criteria   [:* Requirement]
   :bets       [:* Assumption]
   :introduces [:* Any]
   :supersedes [:? Decision]}

  (law "one standing decision per question — two decisions answering one question, neither superseded, contradict each other"
    {:scope :global
     :key :fabric/decision-question-twice
     :offenders [?a ?b]
     :where [(is ?a ::Decision) [?a :val/question ?q] [?b :val/question ?q] (is ?b ::Decision) [(< ?a ?b)]
             (not (fabric-superseded ?a)) (not (fabric-superseded ?b))]})

  (law "a decision supersedes only a decision on its own question"
    {:key :fabric/supersedes-foreign-question
     :offenders [?d ?o]
     :where [(supersedes ?d ?o) [?d :val/question ?q] (is ?o ::Decision) [?o :val/question ?r] [(not= ?q ?r)]]})

  (law "supersession is acyclic — no decision supersedes itself through others"
    {:scope :global
     :key :fabric/supersession-cyclic
     :offenders [?d]
     :rules [[(supersedes+ ?d ?o) (is ?d ::Decision) (supersedes ?d ?o)]
             [(supersedes+ ?d ?o) (is ?d ::Decision) (supersedes ?d ?m) (supersedes+ ?m ?o)]]
     :where [(supersedes+ ?d ?d)]}))

;; ── readings: a stratum above `met` and `due`, feeding neither ──────────────

(defrelation :fabric-superseded
  "Some decision supersedes the decision `?d`."
  [?d]
  [(is ?x ::Decision) (supersedes ?x ?d)])

(defrelation :fabric-standing
  "The decision `?d` stands: no decision supersedes it."
  [?d]
  [(is ?d ::Decision) (not (fabric-superseded ?d))])

(defrelation :fabric-introduced
  "The decision `?d` introduced `?x` — a claim or an element — into the design."
  [?d ?x]
  [(is ?d ::Decision) (introduces ?d ?y) (fabric-resolves ?y ?x)])

(defrelation :fabric-standing-introduces
  "Some standing decision introduced `?x`."
  [?x]
  [(fabric-standing ?d) (fabric-introduced ?d ?x)])

(defrelation :fabric-decision-due
  "The decision `?d` stands, and something it introduced is due: a claim due, or an element owning
   something due."
  [?d]
  [(fabric-standing ?d) (fabric-introduced ?d ?x) (fabric-due ?x)]
  [(fabric-standing ?d) (fabric-introduced ?d ?x) (fabric-owns-due ?x)])

(defrelation :fabric-decision-revisit
  "The decision `?d` stands, and the world assumption `?a` it bets on is not met — unaccepted,
   broken or rebutted."
  [?d ?a]
  [(fabric-standing ?d) (bets ?d ?a) (fabric-world-assumption ?a) (not (fabric-met ?a))])

(defrelation :fabric-retired
  "`?x` was introduced by a superseded decision and by no standing one: it should be removed or
   rehomed."
  [?x]
  [(fabric-superseded ?d) (fabric-introduced ?d ?x) (not (fabric-standing-introduces ?x))])
