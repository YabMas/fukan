(ns fukan.common.vocab.role
  "Structural primitives — `Role`: a part elements PLAY, declared by naming its players. Language,
   not a design concept, like `grouping`: any model says that some of its elements are handlers, or
   entry points, or the writers of a store, and a selection or a law reads that the way it reads a
   sort.

   A role is a QUALITY, not a kind. An element plays any number of roles at once, and playing one
   excludes nothing: a role does not restrict what its players are, as a sort does, and it is never
   a species of `contains`, so it adds no structure — no player is inside a role, and no interior,
   level or footprint changes because an element was given one.

   The edge runs FROM the role TO its players, and that is load-bearing. A node's digest counts its
   own outgoing relations, so a role written as a slot on the element would move the element's
   digest, and every verdict traced at the element would go stale because it was given a role.
   Declared on the role, giving an element a role moves only the role."
  (:require [fukan.canvas.core.structure :refer [defstructure]]))

(defstructure Role
  "A part elements play. The docstring says what playing it means; `:plays` names the players —
   elements of any sort, each of which may play other roles too."
  {:plays [:* Any]})
