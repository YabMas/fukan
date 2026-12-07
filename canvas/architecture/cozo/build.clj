(ns canvas.architecture.cozo.build
  "Self-spec: `fukan.cozo.build` — the NATIVE build. Assembles instance-bearing vars
   straight into a Cozo substrate: value-identity dedup + eid assignment + ref resolution,
   then write the datoms through the shared `cozo-mirror/load-datoms`. The bridge that makes
   Cozo the substrate of record — so it depends on the kernel (assembly + identity) and on
   cozo-mirror's write."
  (:require [fukan.common.vocab.code.operation :refer [Operation]]
            [fukan.common.vocab.code.module :refer [Module]]
            [canvas.architecture.cozo.db :as db]
            [canvas.architecture.cozo.mirror :as cmirror]
            [canvas.architecture.kernel.assemble :as kassemble]
            [canvas.architecture.kernel.reflect :as reflect]
            [canvas.architecture.kernel.substrate :as substrate]))

(Module cozo-build
  "Assemble instance-bearing vars into a Cozo substrate natively — the kernel assembler's
   write side, producing the Cozo substrate of record."
  (Operation vars->cozo
    "Build a Cozo substrate from instance-bearing vars: roots → native datoms (dedup + eids + ref resolution) → load-datoms. Returns the open Cozo db."
    {:signature [:=> [:catn [:vars [:vector :any]]] db/CozoDb]
     :performs  [:throws]
     :delegates [substrate/value-content-key kassemble/emit-instances cmirror/load-datoms]})
  (Operation instances->cozo
    "Build a Cozo substrate from explicit [id InstanceValue] roots (code-emitted instances, not interned vars) — the cozo analog of assemble/assemble-instances."
    {:signature [:=> [:catn [:id+ivs [:vector :any]]] db/CozoDb]
     :performs  [:throws]
     :delegates [kassemble/emit-instances cmirror/load-datoms]})
  (Operation maps->cozo
    "Build a Cozo substrate directly from raw node/rel datom-maps (not InstanceValues) — the low-level entry for hand-building a substrate (dedup + [:entity/id id] ref resolution, then load)."
    {:signature [:=> [:catn [:node-maps [:vector :any]] [:rel-maps [:vector :any]]] db/CozoDb]
     :performs  [:throws]
     :delegates [cmirror/load-datoms]})
  (Operation nss->cozo
    "Build a Cozo substrate natively from the instance-vars of the already-loaded ns-syms — the namespace-scan entry to vars->cozo."
    {:signature [:=> [:catn [:ns-syms [:vector :symbol]]] db/CozoDb]
     :performs  [:throws]
     :delegates [substrate/instance-value?]})
  (Operation with-grammar
    "Reflect the model's grammar into an already-built Cozo db: query the structure tags, reflect → node/rel maps, UPSERT by :entity/id (reuse the eid of a ^:value Schema shared with the model), stamp each node reflection minted without the assembler with its :digest/self, and insert the datoms. Returns the db."
    {:signature [:=> [:catn [:cdb db/CozoDb] [:extra-seeds :any]] db/CozoDb]
     :performs  [:throws :state]                   ; grammar/reflect throws on a dangling grammar ref;
                                                   ; insert-datoms announces its write
     :delegates [db/q cmirror/insert-datoms reflect/reflect kassemble/node-digest]})
  (Operation model->cozo
    "Native FULL build: canvas instance-vars + extraction {:roots :ground} facts → one native Cozo substrate with the extractor's post-build :ground hook run (it grounds the :calls graph) and the grammar reflected. Assembling all roots in one pass resolves cross-refs without a merge. Refuses, before anything is written, a relation end naming no node and two distinct non-value roots sharing an :entity/id."
    {:signature [:=> [:catn [:ns-syms [:vector :symbol]] [:facts :map]] db/CozoDb]
     :performs  [:throws :state]
     ;; NB not db/q: model->cozo reaches `q` only THROUGH load-datoms/with-grammar (which delegate to it),
     ;; never directly — so declaring it here is a transitive-through-public over-declaration (the roll-up
     ;; `delegates :sub` flags it: a public boundary is where one delegation ends and the next begins).
     :delegates [cmirror/load-datoms with-grammar substrate/stamp-stratum]}))
