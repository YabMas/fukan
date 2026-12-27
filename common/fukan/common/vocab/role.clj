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
   Declared on the role, giving an element a role moves only the role.

   A role's players may be NAMED (`:plays`) or DESCRIBED (`:derive`): a selection binding `?n`,
   read the way a law's `:where` is, over the design and the code — every namespace under a
   prefix, every one whose code reaches some other. Its players are both. What a description
   chooses is never written on the role: a tier that reads descriptions (the fabric's role pass)
   records each pairing as a node of its own and feeds it to `plays`, so a player joining or
   leaving moves neither the role's digest nor the player's. `plays` is therefore declared here as
   an OPEN head: the slot is one contribution to it, and a tier may add another."
  (:require [fukan.canvas.core.structure :refer [defstructure defrelation]]))

(defrelation :plays
  "The role `?r` has the player `?n` — named on the role (`:plays`), or found by its description
   (`:derive`) by whatever tier reads descriptions. Open: each source is one contribution.")

(defstructure Role
  "A part elements play. The docstring says what playing it means; `:plays` names the players —
   elements of any sort, each of which may play other roles too — and `:derive`, a selection
   binding `?n`, describes more of them."
  {:plays  [:* Any]
   :derive [:? {:form true} :any]}
  (pass :derive fukan.fabric.players/pass))
