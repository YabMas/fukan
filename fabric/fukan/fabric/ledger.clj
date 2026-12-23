(ns fukan.fabric.ledger
  "Fabric — the LEDGER: evidence, rebuttals and acceptances, appended and never edited (fabric
   model v0.7 §7). fukan owns the FORMAT and reads it; whoever runs sessions stores it.

   A ledger is one or more files, one EDN map per line. Three kinds of record, told apart by their
   keys — `RecordSchema` is the format, and a line it refuses is refused at read time, naming its
   file and line, never skipped:

   - EVIDENCE `{:id :subject :aspect :verdict :by :at :trace}` — a verdict (`:holds`/`:fails`) on
     `:subject`'s `:truth` or `:form`, with the `[identity digest]` of everything the judge read.
     The trace always holds the subject.
   - REBUTTAL `{:id :aim :against :by :at :text}` — a reason against `:aim`, at `:truth` (it does
     not hold) or at `:demand` (it should not be required).
   - ACCEPTANCE `{:id :of :read :by :at}` — a person carrying `:of` (a rebuttal, or a node) as
     residual risk, at the digest `:read`.

   IDENTITIES are strings, joined to the model in rules — never entity references — so a record
   whose subject is gone builds fine and reads as an ORPHAN. A record's own identity is its `:id`,
   which must not collide with any node's (the build refuses a collision). An OBLIGATION is named
   `(obligation-id link claim)`, and its digest `(obligation-id link-digest claim-digest)`.

   TIME. `:at` is an instant, stored as epoch milliseconds. \"Later\" is decided by comparison, never
   arithmetic: the record with the greater `:at` is later, and at one instant the one whose `:id`
   sorts greater (string order) is later. So two records are never simultaneous.

   The PRODUCER (`ledger-facts`) puts every record on the plane `\"ledger\"` as facts and nothing
   else: no rule, no law."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [malli.core :as m]
            [malli.error :as me]
            [fukan.canvas.core.structure :refer [defstructure]]
            [fukan.canvas.core.substrate :as sub]))

;; ── the format ───────────────────────────────────────────────────────────────

(def obligation-separator
  "Joins an obligation's link and claim, in its identity and in its digest."
  "⊗")

(defn ^{:malli/schema [:=> [:cat :string :string] :string]}
  obligation-id
  "The identity string of ω(link, claim) from the two identities — or, given the two digests,
   the obligation's digest."
  [link claim]
  (str link obligation-separator claim))

(defn- split-obligation
  "`[link claim]` when `s` names an obligation, else nil."
  [s]
  (let [parts (str/split s (re-pattern obligation-separator) -1)]
    (when (= 2 (count parts)) parts)))

(def ^:private Instant
  [:fn {:error/message "should be an instant (#inst …)"}
   #(or (inst? %) (instance? java.time.Instant %))])

(def ^:private Id [:string {:min 1}])

(def ^:private TracePair
  [:tuple {:error/message "should be an [identity digest] pair"} Id Id])

(def EvidenceRecord
  [:map {:closed true}
   [:id Id] [:subject Id]
   [:aspect [:enum :truth :form]]
   [:verdict [:enum :holds :fails]]
   [:by Id] [:at Instant]
   [:trace [:vector {:min 1} TracePair]]])

(def RebuttalRecord
  [:map {:closed true}
   [:id Id] [:aim Id]
   [:against [:enum :truth :demand]]
   [:by Id] [:at Instant] [:text :string]])

(def AcceptanceRecord
  [:map {:closed true}
   [:id Id] [:of Id] [:read Id] [:by Id] [:at Instant]])

(defn- record-kind
  [r]
  (cond (contains? r :subject) :evidence
        (contains? r :aim)     :rebuttal
        (contains? r :of)      :acceptance))

(def RecordSchema
  "One ledger line."
  [:multi {:dispatch record-kind
           :error/message "should be evidence (:subject), a rebuttal (:aim) or an acceptance (:of)"}
   [:evidence EvidenceRecord]
   [:rebuttal RebuttalRecord]
   [:acceptance AcceptanceRecord]])

(defn- refuse!
  [file line msg data]
  (throw (ex-info (str file ":" line ": " msg) (merge {:file (str file) :line line} data))))

(defn- check-record!
  "`r` as read from `file` at `line`, or a refusal naming both."
  [file line r]
  (when-not (m/validate RecordSchema r)
    (refuse! file line (str "not a ledger record — " (pr-str (me/humanize (m/explain RecordSchema r))))
             {:record r}))
  (when (and (= :evidence (record-kind r))
             (not-any? #(= (:subject r) (first %)) (:trace r)))
    (refuse! file line "evidence whose trace does not hold its subject" {:record r}))
  r)

(defn- sharing
  "A function answering, for each value it is given, the first equal one it was given."
  []
  (let [seen (java.util.HashMap.)]
    (fn [x] (or (.putIfAbsent seen x x) x))))

(defn- shared
  "Record `r` with its trace's pairs, and the strings in them, taken through `share`. A trace names
   everything a judge read, so a ledger repeats few identities and digests very many times: held
   once each they cost a reading almost nothing, held apart they are most of its heap."
  [share r]
  (cond-> r
    (:subject r) (update :subject share)
    (:trace r)   (update :trace (partial mapv (fn [pair] (share (mapv share pair)))))))

(defn ^{:malli/schema [:=> [:cat [:sequential :any]] [:vector :map]]}
  read-ledger
  "Every record in `files`, in order, each checked against the format. A malformed line — not
   EDN, not one map, not a record — throws, naming its file and line. Blank lines are skipped. Two
   records sharing an `:id` throw, naming both places. Equal trace entries across the records are
   one object (`shared`)."
  [files]
  (let [share   (sharing)
        records (vec (for [f files
                           [n line] (map-indexed (fn [i l] [(inc i) l])
                                                 (str/split-lines (slurp (io/file f))))
                           :when (not (str/blank? line))]
                       (let [r (try (edn/read-string {:readers {'inst #(java.util.Date/from
                                                                         (java.time.Instant/parse %))}}
                                                     line)
                                    (catch Exception e
                                      (refuse! f n (str "not EDN — " (ex-message e)) {})))]
                         (when-not (map? r) (refuse! f n "a ledger line is one map" {}))
                         (with-meta (shared share (check-record! f n r)) {:file (str f) :line n}))))]
    (doseq [[id rs] (group-by :id records) :when (next rs)]
      (throw (ex-info (str "the record id " id " is used twice, at "
                           (str/join " and " (map #(str (:file (meta %)) ":" (:line (meta %))) rs)))
                      {:id id})))
    records))

(defn ^{:malli/schema [:=> [:cat :any :map] :nil]}
  append!
  "Append `record` to the ledger file `file`, after checking it against the format. The ledger's
   one writer-side helper: fukan reads ledgers, it does not keep them."
  [file record]
  (check-record! file :append record)
  (spit (io/file file) (str (pr-str record) "\n") :append true)
  nil)

;; ── carrying records across a rename ─────────────────────────────────────────

(def carry-separator
  "Joins a carried record's id to the original's: `<original id>~<rename digest>`."
  "~")

(defn- rename-id
  "`id` read through `renames` (`{old new}`), an obligation's link and claim each on their own."
  [renames id]
  (if-let [[l c] (split-obligation id)]
    (obligation-id (get renames l l) (get renames c c))
    (get renames id id)))

(defn- ids-named
  "Every identity record `r` names: its subject, aim or what it accepts, and its trace's entries."
  [r]
  (mapcat #(or (split-obligation %) [%])
          (concat (keep r [:subject :aim :of]) (map first (:trace r)))))

(defn- redigest
  "`digest`, as the node `id` names it, read through `moved` (`{id {digest-before digest-now}}`):
   an obligation's halves each on their own."
  [moved id digest]
  (if-let [[l c] (split-obligation id)]
    (let [[dl dc] (or (split-obligation digest) [digest digest])]
      (obligation-id (get-in moved [l dl] dl) (get-in moved [c dc] dc)))
    (get-in moved [id digest] digest)))

(defn ^{:malli/schema [:=> [:cat [:sequential :map] [:map-of :string :string]
                            [:? [:map-of :string [:map-of :string :string]]]]
                       [:vector :map]]}
  carried
  "A COPY of each of `records` that a RENAME touches — `renames` (`{old new}`), for nodes that
   moved: their declarations now written somewhere that gives them other ids, and nothing else
   about them changed. The copy names the new ids wherever the record named the old (subject, aim,
   what it accepts, its trace's entries) and is otherwise the record: the same verdict, `:by` and
   `:at`. It is not a new judgement or a new acceptance — nobody acted again — and its `:id` says
   whose copy it is: `<original id>~<digest of what was carried>`, so carrying the same records the
   same way twice gives the same ids, which a ledger's writer skips.

   A rename moves more than the renamed node's id: a node RELATING to it — an argument resting on
   a claim that moved, a link cancelling one — counts its relations' targets by id, so its digest
   moves too, its content otherwise the same. `moved` (`{id {digest-before digest-now}}`,
   `fukan.fabric.liveness/moved-digests`) says, for each such node, which digest it had before the
   rename — read with its targets' old ids — and which it has now; a record traced at the one is
   copied traced at the other, and a record that names no renamed id but traces such a node is
   carried too. Every other digest is the original's.

   Whether a copy is current is the reading's to decide, as for any record. A node that moved
   without changing has the digests it had; one that changed as it moved is stale under the copy
   as under the original."
  ([records renames] (carried records renames {}))
  ([records renames moved]
   (vec (for [r records
              :let [applied (into (sorted-map) (filter (fn [[o _]] (some #{o} (ids-named r)))) renames)
                    rn      (partial rename-id renames)
                    rd      (fn [i d] (redigest moved (rn i) d))
                    trace   (some->> (:trace r) (mapv (fn [[i d]] [(rn i) (rd i d)])))
                    read    (when (:of r) (rd (:of r) (:read r)))]
              :when (or (seq applied) (not= trace (:trace r)) (not= read (:read r)))
              :let [tag (subs (.formatHex (java.util.HexFormat/of)
                                          (.digest (java.security.MessageDigest/getInstance "SHA-256")
                                                   (.getBytes (pr-str [applied trace read]) "UTF-8")))
                              0 12)]]
          (cond-> (assoc r :id (str (:id r) carry-separator tag))
            (:subject r) (update :subject rn)
            (:aim r)     (update :aim rn)
            (:of r)      (assoc :of (rn (:of r)) :read read)
            (:trace r)   (assoc :trace trace))))))

;; ── the fact sorts ───────────────────────────────────────────────────────────

(defstructure ^:value TraceEntry
  "One thing a judge read, with the digest it had then. An obligation in a trace arrives as two
   entries, its link and its claim."
  {:of     :string
   :digest :string})

(defstructure Evidence
  "A recorded verdict. `:subject` is the subject's identity; for an obligation, `:subject-link`
   and `:subject-claim` carry its halves."
  {:subject       :string
   :subject-link  [:? :string]
   :subject-claim [:? :string]
   :aspect        [:enum "truth" "form"]
   :verdict       [:enum "holds" "fails"]
   :by            :string
   :at            :int
   :traces        [:* TraceEntry]})

(defstructure Rebuttal
  "A recorded reason against `:aim`; for an obligation, `:aim-link`/`:aim-claim` carry its halves."
  {:aim       :string
   :aim-link  [:? :string]
   :aim-claim [:? :string]
   :against   [:enum "truth" "demand"]
   :by        :string
   :at        :int
   :text      :string})

(defstructure Acceptance
  "A person carrying `:of` as residual risk, at the digest `:read`; for an obligation the halves of
   both."
  {:of         :string
   :of-link    [:? :string]
   :of-claim   [:? :string]
   :read       :string
   :read-link  [:? :string]
   :read-claim [:? :string]
   :by         :string
   :at         :int})

;; ── the producer ─────────────────────────────────────────────────────────────

(def plane
  "The plane label the ledger's facts arrive under."
  "ledger")

(defn- millis [t] (if (inst? t) (inst-ms t) (.toEpochMilli ^java.time.Instant t)))

(defn- halves
  "`{k-link a, k-claim b}` when `s` names an obligation."
  [s k-link k-claim]
  (when-let [[a b] (split-obligation s)] {k-link a k-claim b}))

(defn- trace-entries
  [trace]
  (vec (for [[id d] trace
             [i dd] (if-let [[l c] (split-obligation id)]
                      (let [[dl dc] (or (split-obligation d) [d d])] [[l dl] [c dc]])
                      [[id d]])]
         (sub/->InstanceValue ::TraceEntry nil nil {:val/of i :val/digest dd} [] true))))

(defn- record-root
  [r]
  (let [common {:val/by (:by r) :val/at (millis (:at r))}]
    [(:id r)
     (case (record-kind r)
       :evidence
       (sub/->InstanceValue
        ::Evidence (:id r) nil
        (merge common {:val/subject (:subject r)
                       :val/aspect  (name (:aspect r))
                       :val/verdict (name (:verdict r))}
               (halves (:subject r) :val/subject-link :val/subject-claim))
        [{:rk :traces :card :many :targets (trace-entries (:trace r))}]
        false)
       :rebuttal
       (sub/->InstanceValue
        ::Rebuttal (:id r) nil
        (merge common {:val/aim (:aim r) :val/against (name (:against r)) :val/text (:text r)}
               (halves (:aim r) :val/aim-link :val/aim-claim))
        [] false)
       :acceptance
       (sub/->InstanceValue
        ::Acceptance (:id r) nil
        (merge common {:val/of (:of r) :val/read (:read r)}
               (halves (:of r) :val/of-link :val/of-claim)
               (when (split-obligation (:of r)) (halves (:read r) :val/read-link :val/read-claim)))
        [] false))]))

(defn- stale-entry
  "`[entry half]` for the first entry of `trace` naming a node that is gone or has moved: one
   `current` (`{identity #{digest}}`, the digests each node is current at) does not hold at the
   digest named, and that is no record of the ledger (`record-ids`), which `current` cannot tell.
   `half` is that node's `[identity digest]` as the entry names it, an obligation's link and claim
   read on their own. Nil when there is none."
  [trace current record-ids]
  (first (for [[id d :as entry] trace
               [i dd :as half] (if-let [[l c] (split-obligation id)]
                                 (let [[dl dc] (or (split-obligation d) [d d])] [[l dl] [c dc]])
                                 [[id d]])
               :when (not (or (contains? (get current i) dd) (contains? record-ids i)))]
           [entry half])))

(defn ^{:malli/schema [:=> [:cat [:sequential :map] [:map-of :string [:set :string]]] :map]}
  trimmed
  "`records` with each evidence that `current` (`{identity #{digest}}`, the digests each node of a
   model holding no ledger is current at — `fabric-digest-current`) shows stale left out, or, where
   its subject is gone, cut down to the one trace entry that shows it: `{:records :relied}`,
   `:relied` the `[identity digest]` of each node such an entry names at a digest it does not have,
   whether or not the evidence was kept. Stale is SOME entry whose node is gone or has
   moved, so that entry decides it alone. A model of part of the code holds few of the nodes its
   ledger names, so there most evidence is stale for a node that is gone. Every other record is as
   it was: evidence whose entries are all current or name records of the ledger, which `current`
   does not hold, and evidence another record names: cut, its own digest moves. The calculus
   reads a stale record in one place alone: as an ORPHAN, when its subject names nothing — which
   is why only that one is kept. What it saves is load and every pass over the ledger after it: a
   long-lived ledger is mostly evidence a judge gave over code that has moved since."
  [records current]
  (let [named (into #{} (comp (mapcat (fn [r] (concat (map first (:trace r)) (keep r [:of :aim]))))
                              (mapcat #(or (split-obligation %) [%])))
                    records)
        ids   (into #{} (map :id) records)
        cuts  (mapv #(when (and (= :evidence (record-kind %)) (not (named (:id %))))
                       (stale-entry (:trace %) current ids))
                    records)
        ;; its subject still named, or both halves of the obligation it is
        stands? (fn [r] (every? #(or (contains? current %) (contains? ids %))
                                (or (split-obligation (:subject r)) [(:subject r)])))]
    {:records (into [] (keep (fn [[r [e]]] (cond (nil? e) r (stands? r) nil :else (assoc r :trace [e]))))
                    (map vector records cuts))
     :relied  (vec (distinct (keep second cuts)))}))

(defn ^{:malli/schema [:=> [:cat [:sequential :map]] [:vector :any]]}
  ledger-roots
  "The ledger's records as fact roots."
  [records]
  (mapv record-root records))

(defn ^{:malli/schema [:=> [:cat [:sequential :any]] :map]}
  ledger-facts
  "The ledger files `files` as facts on the `\"ledger\"` plane: `{:planes {\"ledger\" roots}}`, to
   merge with whatever other facts the model is built from."
  [files]
  {:planes {plane (ledger-roots (read-ledger files))}})
