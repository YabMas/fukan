(ns fukan.fabric.players
  "Fabric — the ROLE PASS: evaluates a role's description (`Role :derive`) and records each player it
   finds as a `Plays` node (`fukan.fabric.role`). `Role` names it, so a build holding a described
   role runs it whatever else is loaded.

   A description reads the design AND THE CODE — every namespace under a prefix, every namespace
   whose code reaches another — so it is evaluated in a stratum of its own, before the
   instantiation pass and after the code is extracted (`stratum` `:code`, the build's first): the
   design, the code and the facts given, and nothing any producer makes — no instance, no verdict,
   no other role's derived player. Like the instantiation pass it MINTS NOTHING: a description
   binds `?n` to a node the build already holds, a declared element or a code node, and each pair
   it finds is recorded as one `Plays` node on the plane `plane`.

   STABILITY is the description's author's to keep, as a selection's always was: a role must not
   lose a player because the player was fixed (\"reaches the database by any path\" keeps a
   namespace routed through the door; \"holds a connection itself\" does not). The reading names an
   instance that left its role while holding (`:unbound`, `fukan.fabric.liveness`), and says whether
   its player is still in the model: one deleted was not fixed out of its role."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [fukan.cozo.query :as cq]
            [fukan.fabric.facts :as facts]
            [fukan.fabric.role :as role]
            [fukan.fabric.selection :as selection]))

(def plane
  "The plane the role pass puts every `Plays` node on."
  "roles")

(def ^:private forbidden-sorts
  #{:fukan.fabric.claim/Claim :fukan.fabric.generic/Generic ::role/Plays
    :fukan.fabric.ledger/Evidence :fukan.fabric.ledger/Rebuttal :fukan.fabric.ledger/Acceptance})

(defn- refuse-description!
  "Throw unless `form`, the description of the role `rid`, reads the design and the code alone: it
   names no relation of the fabric's own (`fabric-…`), no claim, generic, ledger record or found
   pairing, and not `instance-of`."
  [rid form]
  (doseq [x (tree-seq coll? seq form)
          :let [bad (cond
                      (and (symbol? x) (str/starts-with? (name x) "fabric-")) x
                      (and (symbol? x) (#{"instance-of" "Claim" "Generic" "Plays" "of-role" "player"
                                          "Evidence" "Rebuttal" "Acceptance"} (name x))) x
                      (and (keyword? x) (forbidden-sorts x)) x)]
          :when bad]
    (throw (ex-info (str "the role " rid " describes its players through " (pr-str bad)
                         " — a description reads the design and the code, never claims, verdicts or found players")
                    {:role rid :clause bad}))))

(defn ^{:malli/schema [:=> [:cat :any] [:map-of :string [:set :string]]]}
  derivations
  "`{role-id #{player-id}}` — what each role's description finds in `db`, refusing one that reads
   through the fabric (`refuse-description!`)."
  [db]
  (into {}
        (for [[rid form] (cq/q '[:find ?rid ?d :in $ % :where
                                 (is ?r :fukan.common.vocab.role/Role)
                                 [?r :entity/id ?rid] [?r :val/derive ?d]]
                               db [])
              :let [form (cond-> form (string? form) edn/read-string)]]
          (do (refuse-description! rid form)
              [rid (selection/chosen db form)]))))

(defn ^{:malli/schema [:=> [:cat :any :any] :nil]}
  verify-derivations
  "Refuse, naming the role, a description the WHOLE model `full` answers otherwise than the build
   `input` it was evaluated over — the design, the code and the facts given: one that reads what a
   later producer made (an instance, a found player, a verdict)."
  [input full]
  (let [d (derivations input)
        f (derivations full)]
    (doseq [[rid found] (sort-by key f)
            :let [alone (get d rid #{})]
            :when (not= found alone)]
      (throw (ex-info (str "the role " rid " finds " (count found) " player(s) in the whole model but "
                           (count alone) " in the design and the code — its description reads what a"
                           " producer made after it (an instance, a found player, a verdict)")
                      {:role rid :whole (count found) :input (count alone)})))
    nil))

(defn ^{:malli/schema [:=> [:cat :any] [:vector :map]]}
  plays-nodes
  "Every pairing the descriptions of `db`'s roles find, as facts nodes: `plays:<role>+<player>`,
   naming the role and the player by identity."
  [db]
  (vec (for [[rid players] (sort-by key (derivations db))
             pid players]
         {:sort  ::role/Plays
          :id    (str "plays:" rid "+" pid)
          :slots {:of-role rid :player pid}})))

(defn ^{:malli/schema [:=> [:cat :any] [:map-of :string [:vector :any]]]}
  plays
  "The role pass over `db` (the design and the code): `{plane roots}`, every pairing found. The role
   is pointed at; the player is named, a `Produced` mention, so a build without the code — the
   instantiation pass's — reads the same pairing."
  [db]
  (let [roles (set (map first (cq/q '[:find ?rid :in $ % :where
                                      (is ?r :fukan.common.vocab.role/Role) [?r :entity/id ?rid]]
                                    db [])))]
    {plane (facts/nodes->roots "the role pass" (plays-nodes db) roles)}))

(def pass
  "The role pass, as a build runs it (`fukan.model.pipeline`)."
  {:stratum :code :produce plays :verify verify-derivations})
