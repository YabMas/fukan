(ns fukan.fabric.reference-model.lowest
  "A small model for L-LOW, the lowest-owner law: claims owned by a tool about its operations — one
   operation alone, a step of one, an operation and its own step, an operation together with the
   tool, two operations — a claim about a part that stands behind a declared boundary, and claims
   read from perspectives, from one of which the operation stands alone.
   `fukan.fabric.lowest-owner-test` reads it.

     design   tool ⊃ op ⊃ op-step,  tool ⊃ op2      sealed ⊃ inner (a declared boundary)
     view     op stands alone (a boundary from view)      other     op is part of tool"
  (:require [fukan.canvas.core.structure :refer [defrelation]]
            [fukan.common.vocab.grouping :refer [Grouping]]
            [fukan.fabric.level :refer [Level]]
            [fukan.fabric.claim :refer [Claim]]))

(Grouping goal "What the system is for.")
(Grouping op-step "A step of the operation.")
(Grouping op "One operation of the tool." {:child [op-step]})
(Grouping op2 "Another operation of the tool.")
(Grouping tool "A tool." {:child [op op2]})
(Grouping inner "A part that stands alone.")
(Grouping sealed "A container whose part stands alone." {:child [inner]})
(Grouping view "A perspective from which the operation stands alone.")
(Grouping other "A perspective from which the operation is part of the tool.")

(Level purpose "Intent." {:member [goal]})
(Level shape "Design." {:above purpose :member [tool sealed]})
(Level build "Implementation." {:above shape :produced-on "code"})

(Claim isolated "The operation answers in one pass." {:owner tool :reads [op] :kind "guarantee" :source "judged"})
(Claim deep "The step never blocks." {:owner tool :reads [op-step] :kind "guarantee" :source "judged"})
(Claim nested "The operation runs its step once per call." {:owner tool :reads [op op-step] :kind "guarantee" :source "judged"})
(Claim relational "The operation is the tool's only writer." {:owner tool :reads [tool op] :kind "guarantee" :source "judged"})
(Claim spans "The two operations never run at once." {:owner tool :reads [op op2] :kind "guarantee" :source "judged"})
(Claim on-op "The operation is idempotent." {:owner op :reads [op] :kind "guarantee" :source "judged"})
(Claim op-own-step "The operation's step is pure." {:owner op :reads [op-step] :kind "guarantee" :source "judged"})
(Claim seen-alone "The operation answers in one pass, as the view sees it." {:owner tool :reads [op] :perspective [view] :kind "guarantee" :source "judged"})
(Claim seen-inside "The operation answers in one pass, as the other sees it." {:owner tool :reads [op] :perspective [other] :kind "guarantee" :source "judged"})
(Claim seen-both "The operation answers in one pass, as both see it." {:owner tool :reads [op] :perspective [view other] :kind "guarantee" :source "judged"})
(Claim sealed-reads-inner "The container never writes the part's state." {:owner sealed :reads [inner] :kind "guarantee" :source "judged"})

(defrelation :lowest-model-sealed
  "The reference vocabulary declares `inner` a boundary."
  (:sub :fabric-boundary)
  [?x ?x]
  [(identity ?x "fukan.fabric.reference-model.lowest/inner")])

(defrelation :lowest-model-op-alone-from-view
  "The reference vocabulary declares `op` a boundary from `view`: seen from there it stands alone."
  (:sub :fabric-boundary-from)
  [?x ?p]
  [(identity ?x "fukan.fabric.reference-model.lowest/op") (identity ?p "fukan.fabric.reference-model.lowest/view")])
