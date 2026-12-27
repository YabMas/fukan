(ns canvas.architecture.kernel.attribute
  "Self-spec: ATTRIBUTE SCOPE (`fukan.canvas.core.attribute`) — a slot is written short and means the
   attribute of the structure that declares it. The one place the stored name of a slot is made, and
   the one place a clause's short name is resolved to it. It is handed a tag → declaration lookup and
   holds no registry, so it sits beside the substrate, under the grammar."
  (:require [fukan.common.vocab.code.operation :refer [Operation]]
            [fukan.common.vocab.code.module :refer [Module]]))

(Module core-attribute
  "Which attribute a slot's short name stands for: as a node is written, and as a clause reads it."
  (Operation kernel-attr?
    "Whether an attribute is one the kernel itself stamps on a node: nobody's slot, one name everywhere."
    {:signature [:=> [:cat :keyword] :boolean]})
  (Operation stored-name
    "What a node of a sort stores a slot's short name under: the slot under the structure that declares
     it, an inherited one under its genus."
    {:signature [:=> [:cat :any :keyword :keyword] [:maybe :keyword]]})
  (Operation authored-name
    "The inverse: the short name of a stored attribute."
    {:signature [:=> [:cat :keyword] :keyword]})
  (Operation stored-node
    "A node's attribute map with each short name as its sort stores it."
    {:signature [:=> [:cat :any :map] :map]
     :delegates [stored-name]})
  (Operation stored-attr
    "The attribute of a datom about to be written, refused where it is a slot's short name."
    {:signature [:=> [:cat :keyword] :keyword]
     :performs  [:throws]
     :delegates [kernel-attr?]})
  (Operation resolve-clauses
    "The clauses of one body with each short name resolved by what the body says its variable is, or by
     what is known of it beforehand: what a body around this one says, or a declaration's own subject.
     Refused where neither says anything."
    {:signature [:=> [:cat [:=> [:cat :keyword] :any] :any [:? :map]] :any]
     :performs  [:throws]
     :delegates [stored-name kernel-attr?]})
  (Operation resolve-rule
    "A rule with its body resolved: its head says nothing of its variables, so its body must."
    {:signature [:=> [:cat [:=> [:cat :keyword] :any] :any] :any]
     :performs  [:throws]
     :delegates [resolve-clauses]})
  (Operation resolve-law
    "A law with its body and its rules resolved, its first offender being of the sort it is scoped to.
     In its rules nothing is known beforehand."
    {:signature [:=> [:cat :any :map] :map]
     :performs  [:throws]
     :delegates [resolve-clauses resolve-rule]}))
