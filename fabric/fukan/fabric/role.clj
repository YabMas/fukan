(ns fukan.fabric.role
  "Fabric — the ROLE PASS: the players a role's description finds (`Role :derive`, in
   `fukan.common.vocab.role`), recorded so a generic can select through the role (`(plays ?r ?n)`)
   whoever its players turn out to be.

   A description reads the design AND THE CODE — every namespace under a prefix, every namespace
   whose code reaches another — so it is evaluated in a stratum of its own, before the
   instantiation pass and after the code is extracted (`stratum` `:code`, the build's first): the
   design, the code and the facts given, and nothing any producer makes — no instance, no verdict,
   no other role's derived player. Like the instantiation pass it MINTS NOTHING: a description
   binds `?n` to a node the build already holds, a declared element or a code node, and each pair
   it finds is recorded as one `Plays` node on the plane `plane`.

   The pairing is a node of its own on purpose. Written on the role, a player joining or leaving
   would move the role's digest — what a grant of trust in a claim cites — at every new match;
   written on the player, it would move the player's and stale every verdict traced at it. As a
   node of its own it moves neither: the role's digest covers what was authored (its doc, its
   named players, its description), and an instance `<generic>@<player>` is the same instance
   whether its player was named or found.

   A found player is recorded by its IDENTITY (a `Produced` mention, `fukan.fabric.produced`), never
   by reference: the instantiation pass reads the design without the code, where a code node is
   only its name, and an instance is joined to its player by that name in every build alike.

   STABILITY is the description's author's to keep, as a selection's always was: a role must not
   lose a player because the player was fixed (\"reaches the database by any path\" keeps a
   namespace routed through the door; \"holds a connection itself\" does not). The reading names an
   instance that left its role while holding (`:unbound`, `fukan.fabric.liveness`), and says whether
   its player is still in the model: one deleted was not fixed out of its role."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [fukan.canvas.core.lens :as lens]
            [fukan.canvas.core.structure :refer [defstructure defrelation]]
            [fukan.canvas.core.substrate :as sub]
            [fukan.cozo.query :as cq]
            [fukan.model.extraction :as extraction]
            [fukan.common.vocab.role]
            [fukan.fabric.produced :as produced]
            [fukan.fabric.facts :as facts]))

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

(def plane
  "The plane the role pass puts every `Plays` node on."
  "roles")

(def ^:private forbidden-sorts
  #{:fukan.fabric.claim/Claim :fukan.fabric.generic/Generic ::Plays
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
        (for [[rid form] (cq/q '[:find ?rid ?d :in $ :where
                                 [?r :structure/of :fukan.common.vocab.role/Role]
                                 [?r :entity/id ?rid] [?r :val/derive ?d]]
                               db)
              :let [form (cond-> form (string? form) edn/read-string)]]
          (do (refuse-description! rid form)
              [rid (into (sorted-set) (keep #(produced/id-of db %)) (lens/focus-nodes db form))]))))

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
         {:sort  ::Plays
          :id    (str "plays:" rid "+" pid)
          :slots {:of-role rid :player pid}})))

(defn ^{:malli/schema [:=> [:cat :any] [:map-of :string [:vector :any]]]}
  plays
  "The role pass over `db` (the design and the code): `{plane roots}`, every pairing found. The role
   is pointed at; the player is named, a `Produced` mention, so a build without the code — the
   instantiation pass's — reads the same pairing."
  [db]
  (let [roles (set (map first (cq/q '[:find ?rid :in $ :where
                                      [?r :structure/of :fukan.common.vocab.role/Role] [?r :entity/id ?rid]]
                                    db)))]
    {plane (facts/nodes->roots "the role pass" (plays-nodes db) roles)}))

(defn- declares-description?
  "Whether the namespaces `ns-syms` or the facts `planes` declare a role with a description — what
   decides whether a build pays for the pass."
  [ns-syms planes]
  (let [described? (fn [iv] (and (sub/instance-value? iv) (= :fukan.common.vocab.role/Role (:tag iv))
                                 (some? (get (:scalars iv) :val/derive))))]
    (boolean
     (or (some (fn [n] (some (fn [[_ v]] (described? (when (bound? v) @v))) (ns-interns n))) ns-syms)
         (some (fn [[_ roots]] (some (fn [[_ iv]] (described? iv)) roots)) planes)))))

(extraction/register-design-producer! ::plays {:wants?  declares-description?
                                              :stratum :code
                                              :produce plays
                                              :verify  verify-derivations})
