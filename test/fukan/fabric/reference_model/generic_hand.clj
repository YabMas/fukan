(ns fukan.fabric.reference-model.generic-hand
  "Instances written by hand, which only the instantiation pass may make: one that reads beyond
   its element, two of one generic on one element, one whose kind is not its generic's.
   `fukan.fabric.generic-test` reads it."
  (:require [fukan.common.vocab.grouping :refer [Grouping]]
            [fukan.common.vocab.role :refer [Role]]
            [fukan.fabric.level :refer [Level]]
            [fukan.fabric.claim :refer [Claim]]
            [fukan.fabric.generic :refer [Generic]]))

(Grouping hand-holder "A pattern.")
(Grouping e "An element.")
(Grouping f "An element.")
(Grouping box "A container." {:child [e f]})
(Role roles "Every element." {:plays [e]})

(Level hand-purpose "Intent." {:member []})
(Level hand-shape "Design." {:above hand-purpose :member [hand-holder box]})
(Level hand-build "Implementation." {:above hand-shape :produced-on "code"})

(Generic noted "The element is noted." {:owner hand-holder :kind "guarantee" :source "judged"
                                        :select '[(plays ?r ?n) [?r :entity/name "roles"]]})

(Claim noted-f-wide "The element is noted." {:instance-of noted :owner f :reads [f box] :kind "guarantee" :source "judged"})
(Claim noted-f "The element is noted." {:instance-of noted :owner f :reads [f] :kind "assumption" :source "judged"})
(Claim noted-f-again "The element is noted." {:instance-of noted :owner f :reads [f] :kind "assumption" :source "judged"})
