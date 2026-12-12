(ns fukan.fabric.reference-model.interior
  "A small model for INTERIORS and LEVELS: a module whose operation owns claims of its own, a
   sealed container whose part a vocabulary declares a boundary, and parts no level lists.
   `fukan.fabric.interior-test` reads it.

     design   tool ⊃ op ⊃ op-step      sealed ⊃ inner (a declared boundary)      stray (no level)"
  (:require [fukan.canvas.core.structure :refer [defrelation]]
            [fukan.common.vocab.grouping :refer [Grouping]]
            [fukan.fabric.level :refer [Level]]
            [fukan.fabric.claim :refer [Claim]]))

(Grouping goal "What the system is for.")
(Grouping op-step "A step of the operation.")
(Grouping op "One operation of the tool." {:child [op-step]})
(Grouping tool "A tool." {:child [op]})
(Grouping inner "A part that stands alone.")
(Grouping sealed "A container whose part stands alone." {:child [inner]})
(Grouping stray "An element nothing contains and no level lists.")

(Level purpose "Intent." {:member [goal]})
(Level shape "Design." {:above purpose :member [tool sealed]})
(Level build "Implementation." {:above shape :produced-on "code"})

(Claim op-answers "The operation answers in one pass." {:owner op :reads [op] :kind "guarantee" :source "judged"})
(Claim tool-uses-op "The tool calls the operation for every request." {:owner tool :reads [op] :kind "guarantee" :source "judged"})
(Claim tool-steps "The operation's step is the tool's only writer." {:owner tool :reads [op-step] :kind "guarantee" :source "judged"})
(Claim inner-holds "The part keeps its own state." {:owner inner :reads [inner] :kind "guarantee" :source "judged"})
(Claim sealed-reads-inner "The container never writes the part's state." {:owner sealed :reads [inner] :kind "guarantee" :source "judged"})
(Claim stray-claim "Something about the stray element." {:owner stray :reads [stray] :kind "guarantee" :source "judged"})

(defrelation :interior-model-sealed
  "The reference vocabulary declares `inner` a boundary: it stands alone, from inside `sealed` too."
  (:sub :fabric-boundary)
  [?x ?x]
  [(identity ?x "fukan.fabric.reference-model.interior/inner")])
