(ns canvas.architecture.kernel.declared
  "Self-spec: a structure as the Lexicon shape it declares (`fukan.canvas.core.declared`), beside the
   substrate and under the grammar: it holds no registry."
  (:require [fukan.common.vocab.code.operation :refer [Operation]]
            [fukan.common.vocab.code.module :refer [Module]]))

(Module core-declared
  "What a structure's Lexicon shape says, read as the kernel's structure definition."
  (Operation shape-name
    "The shape a sort's tag names. Throws for a sort whose own name holds a dot."
    {:signature [:=> [:cat :keyword] :keyword]
     :performs  [:throws]})
  (Operation sdef->shape
    "The shape a structure definition declares."
    {:signature [:=> [:cat :any] :any]
     :performs  [:throws]})
  (Operation read-shape
    "The structure definition a shape declares."
    {:signature [:=> [:cat :any] :any]
     :performs  [:require :throws]}))
