(ns fukan.fabric.reference-model.cites
  "A small model for the citation law: elements whose docstrings cite in brackets, or only look as
   if they do, and statements that cite one another. `fukan.fabric.cites-test` reads it."
  (:require [fukan.common.vocab.grouping :refer [Grouping]]
            [fukan.fabric.level :refer [Level]]
            [fukan.fabric.claim :refer [Claim Guarantee]]
            [fukan.fabric.justification :refer [Justification]]))

(Grouping goal "What the system is for.")
(Grouping cites-a-claim "Answers in one pass, as [answers-once] states.")
(Grouping cites-the-gone "Waits its turn [a-claim-since-deleted].")
(Grouping plain "Answers in one pass.")
(Grouping undocumented)
(Grouping shapes "Takes [:map [:n :int]], `[?n ?d]`, [x], [Event] and [a b]; see [the guide](g.md).")

(Level purpose "Intent." {:member [goal]})
(Level shape "Design." {:above purpose :member [cites-a-claim cites-the-gone plain undocumented shapes]})
(Level build "Implementation." {:above shape :produced-on "code"})

(Claim answers-once "It answers in one pass." {:owner plain :reads [plain] :kind "guarantee" :source "judged"})
(Guarantee answers-in-order "It answers in order, since [answers-once] holds, never by [a-claim-since-deleted]."
  {:owner plain :reads [plain] :source "judged"})
(Justification in-order "Follows from [answers-once] alone."
  {:owner plain :target answers-in-order :premises [answers-once] :form "composition"})
