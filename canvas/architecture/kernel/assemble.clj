(ns canvas.architecture.kernel.assemble
  "Self-spec: the global ASSEMBLER (`fukan.canvas.core.assemble`) — a boundary sketch. Walks
   authored InstanceValues (explicit `[id InstanceValue]` roots) into plain node/rel datom-MAPS:
   stamp identity, walk inline values, resolve refs. The maps are engine-neutral; the native Cozo
   build writes them to the substrate. References between instances are ordinary var-refs resolved
   here, so there is no merge/cross-ref pass; the identity internals are not sketched."
  (:require [fukan.common.vocab.code.operation :refer [Operation]] [fukan.common.vocab.code.module :refer [Module]]
            [canvas.architecture.kernel.substrate :as substrate]))

;; entity-name "assemble" (corresponds to the ns) on a distinct var, so the nested Operation can
;; keep its own var without colliding with the Module's.
(Module ^{:name "assemble"} assemble-faculty
  "Walk instance-bearing roots into the engine-neutral {:nodes :rels} datom-maps the build writes."
  (Operation node-digest
    "The SHA-256 of one node's content: every attribute its node map holds except its id and its
     own :digest/self (a :digest/source counts), and its
     outgoing relations, each counted once per :rel/id, by every attribute each holds except :rel/id
     and :rel/from, the relations sorted by those attributes. The one function that computes a
     node's digest."
    {:signature [:=> [:catn [:node :map] [:rels [:vector :map]]] :string]})
  (Operation emit-instances
    "Walk [id InstanceValue] roots into {:nodes :rels} maps — what the native Cozo build (and the
     grammar reflector / malli dialect) assemble from. Every node map it emits carries its
     :digest/self."
    {:signature [:=> [:catn [:id+ivs [:vector :any]]] :any]
     :performs  [:throws]
     :delegates [substrate/value-content-key substrate/var-id node-digest]}))   ; stamps value / var identity and the digest on each node
