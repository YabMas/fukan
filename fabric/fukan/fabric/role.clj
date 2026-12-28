(ns fukan.fabric.role
  "Fabric — `Plays`: one player a role's description found (`Role :derive`, in
   `fukan.common.vocab.role`), so a generic can select through the role (`(plays ?r ?n)`) whoever its
   players turn out to be. The role pass makes them (`fukan.fabric.players`).

   The pairing is a node of its own on purpose. Written on the role, a player joining or leaving
   would move the role's digest — what a grant of trust in a claim cites — at every new match;
   written on the player, it would move the player's and stale every verdict traced at it. As a
   node of its own it moves neither: the role's digest covers what was authored (its doc, its
   named players, its description), and an instance `<generic>@<player>` is the same instance
   whether its player was named or found.

   A found player is recorded by its IDENTITY (a `Produced` mention, `fukan.fabric.produced`), never
   by reference: the instantiation pass reads the design without the code, where a code node is
   only its name, and an instance is joined to its player by that name in every build alike."
  (:require [fukan.canvas.core.structure :refer [defstructure defrelation]]
            [fukan.common.vocab.role]
            [fukan.fabric.produced]))

(defstructure Plays
  "One player a role's description found: the role (`:of-role`) and the player (`:player`), named by
   identity. Made by the role pass, never authored."
  {:of-role Any
   :player  Any})

(defrelation :fabric-plays-found
  "The role `?r` has the player `?n` its description found — a contribution to `plays`, so a
   selection reads a found player as it reads a named one."
  (:sub :plays)
  [?r ?n]
  [(is ?p ::Plays) (of-role ?p ?r) (player ?p ?n)])
