(ns canvas.claims.digests
  "What giving every node a stored identity and digest commits fukan to (W1, kernel identity and
   digests). Each Claim's name is the id the design record carries for it and its docstring is the
   record's statement."
  (:require [canvas.vocab.claim :refer [Claim]]
            [canvas.architecture.kernel.assemble :as assemble]
            [canvas.architecture.kernel.rules :as rules]
            [canvas.architecture.cozo.build :as build]
            [canvas.architecture.cozo.query :as query]
            [canvas.architecture.ingestion.extraction :as extraction]
            [canvas.architecture.orchestration.cli :as cli]
            [canvas.architecture.projection.instance :as instance]))

(Claim every-node-stores-its-digest
  "Every node the assembler emits — authored, produced on any plane, or a ^:value — is stored with
   :digest/self, the value node-digest gives its node map and outgoing relations; so is every node
   grammar reflection mints without the assembler, which with-grammar stamps with node-digest
   before writing it."
  {:about [assemble/emit-instances assemble/node-digest build/with-grammar] :evidence "round"})

(Claim one-digest-function
  "node-digest is the only function that computes a node's digest, and the elements verb's
   :declaration is the node's stored :digest/self."
  {:about [assemble/node-digest cli/element-rows] :evidence "round"})

(Claim digest-is-reproducible
  "Two builds of an unchanged tree store the same :digest/self on every node and the same
   :digest/source on every function and namespace."
  {:about [assemble/node-digest] :evidence "round"})

(Claim digest-moves-with-own-content
  "A node's :digest/self moves when an attribute it holds or one of its own outgoing relations
   moves, and does not move when only a node it references changes, since a target counts by its
   id; a ^:value target's id is its content key, so a value's content counts. Its docstring counts
   only where its sort is a statement sort, whose docstring is what it says: any other docstring
   is presentation, and rewording one moves no digest. A relation of a slot declared
   `{:digest false}` counts in none."
  {:about [assemble/node-digest] :evidence "round"})

(Claim digest-is-not-authored-content
  "The digest attributes sit outside the :val/ namespace, so no law, print-dual or describe output
   reads them as something an author wrote."
  {:about [assemble/emit-instances instance/instance-form] :evidence "round"})

(Claim source-digest-tracks-text
  "Every extracted function carries :digest/source, the SHA-256 of its defining forms, and every
   extracted namespace the SHA-256 of its file's forms but those defining an extracted function,
   each read and printed back without docstrings; positions are not hashed, so editing one
   function's body moves exactly that function's source digest — not its namespace's, which moves
   with its ns form and the forms it holds outside every function — and rewording a docstring, a
   comment or the layout moves neither."
  {:about [extraction/extraction] :evidence "round"})

(Claim digest-relations-read-stored
  "(identity ?n ?id) and (digest ?n ?d) are single-bodied substrate rules over :entity/id and
   :digest/self, and both attributes have a fixed bucket, so a call to either compiles to direct
   stored-relation access with no view; a function's :digest/self covers its :digest/source, so
   one stored digest answers whether a node moved."
  {:about [rules/core-rules query/cozo-query] :evidence "round"})

(Claim dangling-reference-refused
  "A build in which a relation end names an :entity/id that no node has throws before anything is
   written, naming the referring node, the slot and the missing id."
  {:about [build/cozo-build build/model->cozo] :evidence "round"})

(Claim id-collision-refused
  "A build in which two distinct roots share an :entity/id throws before anything is written,
   naming both, unless both are ^:value nodes, for which sharing an id is their meaning."
  {:about [build/cozo-build build/model->cozo] :evidence "round"})

(Claim elements-shape-kept
  "The elements verb's rows keep their keys and their order, and :declaration stays a 64-character
   lowercase hex digest."
  {:about [cli/element-rows] :evidence "round"})

(Claim substrate-rules-are-single-bodied
  "The fixed substrate rules are named, fact, plane, design, identity and digest, each one body
   over stored attributes, so the compiler inlines each at its call site rather than emitting a
   rule."
  {:about [rules/core-rules] :evidence "round"})
