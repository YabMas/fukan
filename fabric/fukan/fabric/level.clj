(ns fukan.fabric.level
  "Fabric — `Level`: a position on the ladder a project's claims are stated at (fabric model v0.7
   §4.2). The tier fixes no levels; a project authors them, and this phase admits exactly one
   ladder of three — intent, design, implementation, by whatever names the project gives them.

   MEMBERSHIP has two spellings, one per origin, and neither teaches a producer about levels:

   - an AUTHORED node belongs to a level by being a `:member` of it;
   - a PRODUCED node belongs to a level by its plane label: a level that names a plane in
     `:produced-on` holds every node a producer put on that plane (`\"code\"` for implementation).

   `(fabric-level-of ?e ?l)` reads both. An element belongs to at most one level (a law), and an element
   in no level owns no claim (`fukan.fabric.claim`).

   The slot is `:produced-on`, not `:plane`: a scalar slot is stored as `:val/<slot>`, and
   `:val/plane` is the attribute the kernel stamps on produced nodes — a Level with a `:plane`
   slot would read as a node produced on that plane."
  (:require [fukan.canvas.core.structure :refer [defstructure defrelation]]))

(defstructure Level
  "One position on the ladder. `:above` names the level directly above it — the top level names
   none. `:member` lists the authored elements at this level; `:produced-on` names the plane whose
   produced nodes are at this level.

   The laws are the ladder's shape in this phase: one ladder, three rungs, nothing beside it."
  {:above       [:? Level]
   :member      [:* Any]
   :produced-on [:? :string]}

  (law "there is one top level — at most one level names no level above it"
    {:scope :global
     :key :fabric/level-two-tops
     :offenders [?a ?b]
     :where [(is ?a ::Level) (not-join [?a] (above ?a ?x))
             (is ?b ::Level) (not-join [?b] (above ?b ?y))
             [(< ?a ?b)]]})

  (law "the ladder does not branch — no two levels sit directly below one level"
    {:scope :global
     :key :fabric/level-branches
     :offenders [?a ?b]
     :where [(above ?a ?u) (above ?b ?u) (is ?a ::Level) (is ?b ::Level) [(< ?a ?b)]]})

  (law "every level is one of three rungs below the top — no deeper level, and no cycle"
    {:key :fabric/level-off-the-ladder
     :offenders [?l]
     :rules [[(rung ?l) (is ?l ::Level) (not-join [?l] (above ?l ?x))]
             [(rung ?l) (above ?l ?t) (is ?t ::Level) (not-join [?t] (above ?t ?x))]
             [(rung ?l) (above ?l ?s) (above ?s ?t) (is ?t ::Level) (not-join [?t] (above ?t ?x))]]
     :where [(not (rung ?l))]})

  (law "a ladder has three rungs — a top level has a level two below it"
    {:key :fabric/level-ladder-short
     :offenders [?t]
     :rules [[(bottom-of ?t) (above ?s ?t) (above ?b ?s)]]
     :where [(is ?t ::Level) (not-join [?t] (above ?t ?x)) (not (bottom-of ?t))]})

  (law "an element belongs to at most one level"
    {:scope :global
     :key :fabric/element-in-two-levels
     :offenders [?e ?a ?b]
     :where [(fabric-level-of ?e ?a) (fabric-level-of ?e ?b) [(< ?a ?b)]]}))

(defrelation :fabric-level-of
  "`?e` is at level `?l`: an authored member of it, or produced on the plane it names."
  [?e ?l]
  [(member ?l ?e) (is ?l ::Level)]
  [(is ?l ::Level) [?l :val/produced-on ?p] (plane ?e ?p)])

(defrelation :fabric-top-level
  "`?l` is the top of the ladder — the intent level in this phase."
  [?l]
  [(is ?l ::Level) (not-join [?l] (above ?l ?x))])
