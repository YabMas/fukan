(ns canvas.architecture.projection.instance
  "Self-spec: the INSTANCE projection (`fukan.canvas.projection.instance`) — the
   print-dual of the INSTANCE surface, `structure-form`'s sibling one stratum
   down: a model node renders back as the def-emitting form that authored it.
   Three renders from the same parts: the faithful data form, a focus rendered
   as authored forms (the textual model explorer), and `check` output with each
   offender quoted as its form. With this, the model — not just the grammar —
   talks back in the language it was written in."
  (:require [fukan.common.vocab.code.kind :refer [Kind]] [fukan.common.vocab.code.operation :refer [Operation]] [fukan.common.vocab.code.module :refer [Module]]
            [canvas.architecture.kernel.structure :as kernel]
            [canvas.architecture.kernel.substrate :as substrate]
            [canvas.architecture.kernel.lens :as lens-engine]
            [canvas.architecture.kernel.typing :as typing]
            [canvas.architecture.cozo.query :as query]))

(Module projection-instance
  "Render model nodes back as their authored instance forms."
  (Kind Text :string)                               ; a formatted render
  (Kind Focus [:or [:vector :int] [:vector :any]])  ; an eid set or datalog clauses (most-specific branch first)
  (Operation instance-form
    "A model node rendered back as its authored instance form (the data dual)."
    {:signature [:=> [:catn [:db substrate/StructureDb] [:eid substrate/Eid]] kernel/Form]
     :performs  [:throws :state]                   ; render-type → the query compiler
     :delegates [kernel/structure-by-tag typing/render-type query/rels-from query/entity]})   ; resolve the structure + render refined targets + read the graph
  (Operation doc-text
    "A docstring rendered as it was AUTHORED — a real multi-line string, not a pr-str'd one.
     Shared with the grammar dual: an escaping rule stated twice differs twice."
    {:signature [:=> [:catn [:doc :string]] :string]})
  (Operation instance-text
    "instance-form, formatted like the authored source (aligned slot map)."
    {:signature [:=> [:catn [:db substrate/StructureDb] [:eid substrate/Eid]] Text]
     :performs  [:throws :state]})                 ; via instance-form
  (Operation focus-text
    "A focus (clauses or eids) rendered as its authored forms — the textual model explorer."
    {:signature [:=> [:catn [:db substrate/StructureDb] [:focus Focus]] Text]
     :performs  [:throws :state]                   ; via focus-nodes (the query compiler)
     :delegates [lens-engine/focus-nodes]})
  (Operation violations-text
    "check output with each offender quoted as its authored form, fix-adjacent."
    {:signature [:=> [:catn [:db substrate/StructureDb] [:violations [:vector kernel/Violation]]] Text]
     :performs  [:throws :state]}))                 ; via instance-text
