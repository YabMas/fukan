(ns fukan.fabric.reference-model.clean
  "A small model that breaks none of the fabric's laws: a three-rung ladder, a tool with two
   operations, and claims each owned at the lowest element their reads allow — the tool's about the
   tool and an operation together, and about both operations; an operation's about itself.
   `fukan.fabric.reference-test` reads it for a liveness reading whose `:laws` is empty.

     design   tool ⊃ op, op2"
  (:require [fukan.common.vocab.grouping :refer [Grouping]]
            [fukan.fabric.level :refer [Level]]
            [fukan.fabric.claim :refer [Claim]]))

(Grouping goal "What the system is for.")
(Grouping op "One operation of the tool.")
(Grouping op2 "Another operation of the tool.")
(Grouping tool "A tool." {:child [op op2]})

(Level purpose "Intent." {:member [goal]})
(Level shape "Design." {:above purpose :member [tool]})
(Level build "Implementation." {:above shape :produced-on "code"})

(Claim relational "The operation is the tool's only writer." {:owner tool :reads [tool op] :kind "guarantee" :source "judged"})
(Claim spans "The two operations never run at once." {:owner tool :reads [op op2] :kind "guarantee" :source "judged"})
(Claim on-op "The operation is idempotent." {:owner op :reads [op] :kind "guarantee" :source "judged"})
