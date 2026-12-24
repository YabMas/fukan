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
    "The SHA-256 of one node's content: every attribute its node map holds except its id, its own
     :digest/self, :digest/with-doc and :digest/before (a :digest/source counts) and — unless its sort is a
     statement sort, or :doc? asks for it — its docstring, and its outgoing relations, each counted
     once per :rel/id, by every attribute each holds except :rel/id and :rel/from, the relations
     sorted by those attributes. :before? asks for the digest before the node's source digest took
     in more of its source. The one function that computes a node's digest."
    {:signature [:=> [:cat :map [:vector :map] [:? [:map [:doc? {:optional true} :boolean] [:before? {:optional true} :boolean]]]] :string]})
  (Operation stamped
    "A node map carrying its :digest/self and, where that leaves a docstring out, its
     :digest/with-doc, and where its producer widened its source digest, its :digest/before — all
     computed by node-digest, any the map arrived with replaced."
    {:signature [:=> [:cat :map [:vector :map]] :map]
     :delegates [node-digest]})
  (Operation emit-instances
    "Walk [id InstanceValue] roots into {:nodes :rels} maps — what the native Cozo build (and the
     grammar reflector / malli dialect) assemble from. Every node map it emits carries its
     :digest/self."
    {:signature [:=> [:catn [:id+ivs [:vector :any]]] :any]
     :performs  [:throws]
     :delegates [substrate/value-content-key substrate/var-id stamped]}))   ; stamps value / var identity and the digest on each node
