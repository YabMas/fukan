(ns fukan.common.vocab.interior
  "Structural primitives — what is INSIDE and what can be seen from outside. Language, like
   `grouping`: any container shows some of its parts and hides others, and a part others see may do
   its work through ones they cannot. Reasoning needs exactly this of code — a change to something
   hidden shows only in what works through it — and may know no package's words for it, so the
   words are declared here and each package that extracts code says which of its nodes they are true
   of.

   Every relation is an OPEN head: a package's extractor contributes the rows, and with none loaded
   a relation is empty."
  (:require [fukan.canvas.core.structure :refer [defrelation]]))

(defrelation :shows
  "The container `?n` shows its part `?f`: others may reach it.")

(defrelation :hides
  "The container `?n` hides its part `?f`: only what is inside reaches it.")

(defrelation :works-through
  "What `?f` does is done partly in the hidden `?k`, which it reaches directly: a change to `?k` is a
   change to what `?f` does.")

(defrelation :body-of
  "`?m` is a piece of what `?f` does, written apart from it in the same container.")
