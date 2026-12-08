(ns fukan.fabric.carry-model
  "A small model for CARRYING: a whole whose guarantee is argued from its part's, an unrelated
   guarantee beside them, an accepted assumption, and an implementation-level claim, owned by a namespace of the
   code plane, about two of its functions. `fukan.fabric.carry-test` rewords claims and edits code under it."
  (:require [fukan.common.vocab.grouping :refer [Grouping]]
            [fukan.fabric.level :refer [Level]]
            [fukan.fabric.claim :refer [Claim]]
            [fukan.fabric.produced :refer [Produced]]
            [fukan.fabric.realizes :refer [Realizes]]
            [fukan.fabric.justification :refer [Justification]]))

(Grouping goal "What the system is for.")
(Grouping part "A part of the system.")
(Grouping whole "The system." {:child [part]})
(Grouping aside "Something unrelated.")

(Level purpose "Intent." {:member [goal]})
(Level shape "Design." {:above purpose :member [whole part aside]})
(Level build "Implementation." {:above shape :produced-on "code"})

(Realizes whole-serves "The system serves the goal." {:lower whole :upper goal})
(Realizes aside-serves "The unrelated thing serves it too." {:lower aside :upper goal})

(Claim goal-met "The goal is met." {:owner goal :reads [goal] :kind "guarantee" :source "judged"})
(Claim part-holds "The part keeps its records." {:owner part :reads [part] :kind "guarantee" :source "judged"})
(Claim whole-holds "The system keeps its records." {:owner whole :reads [whole] :kind "guarantee" :source "judged"})
(Claim aside-holds "The unrelated thing works." {:owner aside :reads [aside] :kind "guarantee" :source "judged"})
(Claim part-assumes "Records arrive in order." {:owner part :reads [part] :kind "assumption" :source "judged"})
(Claim code-correct "f and g are correct."
  {:owner (Produced {:id "demo.core"}) :reads [(Produced {:id "demo.core/f"}) (Produced {:id "demo.core/g"})]
   :kind "guarantee" :source "judged"})

(Justification j-whole "A part that keeps its records keeps the system's."
  {:owner whole :target whole-holds :premises [part-holds] :form "composition"})
