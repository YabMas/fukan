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

(defn ^{:malli/schema [:=> [:cat [:sequential :any]] [:vector :map]]}
  read-ledger
  "Every record in `files`, in order, each checked against the format. A malformed line — not
   EDN, not one map, not a record — throws, naming its file and line. Blank lines are skipped. Two
   records sharing an `:id` throw, naming both places."
  [files]
  (let [records (vec (for [f files
                           [n line] (map-indexed (fn [i l] [(inc i) l])
                                                 (str/split-lines (slurp (io/file f))))
                           :when (not (str/blank? line))]
                       (let [r (try (edn/read-string {:readers {'inst #(java.util.Date/from
                                                                         (java.time.Instant/parse %))}}
                                                     line)
                                    (catch Exception e
                                      (refuse! f n (str "not EDN — " (ex-message e)) {})))]
                         (when-not (map? r) (refuse! f n "a ledger line is one map" {}))
                         (with-meta (check-record! f n r) {:file (str f) :line n}))))]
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

(defn- moved-entry
  "`[entry half]` for the first entry of `trace` with a node `current` (`{identity digest}`) holds
   at another digest — `half` that node's `[identity digest]` as the entry names it, an obligation's
   link and claim read on their own — or nil."
  [trace current]
  (first (for [[id d :as entry] trace
               [i dd :as half] (if-let [[l c] (split-obligation id)]
                                 (let [[dl dc] (or (split-obligation d) [d d])] [[l dl] [c dc]])
                                 [[id d]])
               :let [now (get current i)]
               :when (and now (not= now dd))]
           [entry half])))

(defn ^{:malli/schema [:=> [:cat [:sequential :map] [:map-of :string :string]] :map]}
  trimmed
  "`records` with each evidence that `current` (`{identity digest}`, of a model holding no ledger)
   shows stale cut down to the one trace entry that shows it: `{:records :relied}`, `:relied` the
   `[identity digest]` of each node such an entry names at a digest it no longer has — stale is
   SOME entry not current, so that entry decides it alone. Every other record is as it was, and so
   is evidence `current` cannot tell stale (none of its entries names a node `current` holds at
   another digest) and evidence another record names: cut, its own digest moves. A stale record decides
   nothing else the calculus reads, so only its trace and its own digest change. What it saves is
   load: evidence a judge gave over code that has moved since keeps nothing of a trace that may
   hold thousands of entries."
  [records current]
  (let [named (into #{} (comp (mapcat (fn [r] (concat (map first (:trace r)) (keep r [:of :aim]))))
                              (mapcat #(or (split-obligation %) [%])))
                    records)
        cuts  (mapv #(when (and (= :evidence (record-kind %)) (not (named (:id %))))
                       (moved-entry (:trace %) current))
                    records)]
    {:records (mapv (fn [r [e]] (if e (assoc r :trace [e]) r)) records cuts)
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
