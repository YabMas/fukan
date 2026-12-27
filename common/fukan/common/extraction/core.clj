(ns fukan.common.extraction.core
  "The Clojure code-structure extractor — fukan parsing its OWN `src/`. The PL-specific half of the
   extraction seam: the only place that knows Clojure. It reads clj-kondo's `:analysis` output and
   maps Clojure constructs onto the code vocab:

     ns                      → Module      (a cohesion boundary)
     defn / defn- / defmulti → Operation   (a unit of computation — defmulti is a dispatch point)
     defmethod               → Fulfilment  (a satisfier — the supply half of a call)
     defonce / ^:dynamic, and a def made by what makes state → Var (what keeps something)

   The extraction seam is its OWN area (`fukan.common.extraction/`), NOT part of the code vocabulary it
   populates: it mints no structures, it realizes the `fukan.model.extraction` plug-point. The
   Clojure-specific Operation mapping, effect classification, and Module assembly (the generic
   extracted-root wrapper) all live under `fukan.common.extraction.clojure.*`. This namespace is
   the shared orchestration — run clj-kondo, group, call the element builders → the engine-agnostic
   FACTS `{:roots …}`. Every extracted entity is a FLAT root with a natural-key id (`\"ns\"` for a
   Module, `\"ns/op\"` for an Operation), and cross-references — a Module's `:child`, an Operation's
   `:calls` — are `substrate/Ref`s BY that id, so the ONE assembler links them exactly as it links
   authored var-refs (dedup by id, no post-build eid-arithmetic pass). The extractor OWNS no
   vocabulary — it EMITS instances by tag (the BUILD stamps provenance at the merge). It is the HOOK for
   the `fukan.model.extraction` plug-point; the composition root registers `extract-roots` as the fact
   extractor. clj-kondo is the wheel we don't reinvent."
  (:require [clj-kondo.core :as kondo]
            [clojure.java.io :as io]
            [clojure.set :as set]
            [clojure.string :as str]
            [clojure.tools.reader :as reader]
            [clojure.tools.reader.reader-types :as reader-types]
            [fukan.common.extraction.clojure.effect :as clj-effect]
            [fukan.common.extraction.clojure.method :as clj-method]
            [fukan.common.extraction.clojure.module :as clj-module]
            [fukan.common.extraction.clojure.operation :as clj-operation]
            [fukan.common.extraction.clojure.variable :as clj-variable]
            [fukan.common.generated-names :refer [printed]]))

(def ^:private max-shares
  "How many clj-kondo runs one extraction is split into, given the processors for them. On brian
   (2017 files) one run takes 25 s, eight 4.7 s and sixteen 3.9 s."
  8)

(def ^:private min-share
  "The fewest files worth a clj-kondo run of their own."
  32)

(defn- source-files
  "Every file under the directory `dir` that clj-kondo reads when handed the directory: the
   extensions it lints, but not what a library exports as clj-kondo configuration."
  [^java.io.File dir]
  (filter (fn [^java.io.File f]
            (and (re-find #"\.(clj|cljs|cljc|cljd|edn)$" (.getName f))
                 (not (str/includes? (.getPath f) "clj-kondo.exports"))
                 (.isFile f)))
          (file-seq dir)))

(defn- shares
  "`paths` as the `:lint` lists of the clj-kondo runs to make over them. Directories are opened into
   their files and dealt out largest first, so the runs finish together; a file or a jar is left as
   given. One share, `paths` untouched, when there is too little to split."
  [paths]
  (let [{dirs true others false} (group-by #(.isDirectory (io/file %)) paths)
        files (sort-by (fn [^java.io.File f] [(- (.length f)) (.getPath f)])
                       (distinct (mapcat #(source-files (io/file %)) dirs)))
        n     (min max-shares (.availableProcessors (Runtime/getRuntime))
                   (quot (count files) min-share))]
    (if (< n 2)
      [(vec paths)]
      (let [dealt (reduce (fn [acc [i ^java.io.File f]] (update acc (mod i n) conj (.getPath f)))
                          (vec (repeat n [])) (map-indexed vector files))]
        (update dealt 0 into others)))))

(defn- run-shares
  "`run` over every share at once, the results in order. Each runs under this thread's bindings:
   clj-kondo reads an auto-resolved keyword against `*ns*`, so a dispatch value spelled `::k` would
   otherwise come back under whatever namespace a pool thread happens to be in."
  [run shares]
  (if (= 1 (count shares))
    [(run (first shares))]
    (let [pool (java.util.concurrent.Executors/newFixedThreadPool (count shares))]
      (try
        (->> shares
             (mapv (fn [share] (.submit pool ^Callable (bound-fn [] (run share)))))
             (mapv (fn [^java.util.concurrent.Future f]
                     (try (.get f)
                          (catch java.util.concurrent.ExecutionException e (throw (ex-cause e)))))))
        (finally (.shutdownNow pool))))))

(defn- analyze
  "Run clj-kondo over `paths` and return its `:analysis` — namespace + var
   definitions. Reads source and writes nothing; deterministic output.

   A large tree is read by several runs side by side (`shares`), because one run, clj-kondo's own
   `:parallel` included, spends most of its time on one core. What a run knows only from having read
   the file on the OTHER end of a usage — the arities and the macro flag of the var it names — is
   then missing for a usage that crosses runs. Nothing here reads those: which var a usage names
   comes from its own file's `ns` form. With clj-kondo's cache on they would come from the cache, and
   the runs would contend for its lock, so it is off; a source-only run also overwrites the entries
   a project's lint wrote there with its dependencies' configuration.

   Throws when clj-kondo could not PARSE a file. Its analysis simply omits a file it cannot read, so
   without this the file's namespace and every function in it vanished from the model with nothing
   saying so: `check` answered satisfied over code nobody read, and a design element whose code was
   in that file read as paired with nothing. A build that could not read the code is undecidable,
   which is what a throw from extraction becomes.

   `:syntax` findings only. Any other finding clj-kondo raises — at whatever level a project's own
   configuration sets it — is lint about code it DID read, and none of it costs the model a node."
  [paths]
  (let [run        (fn [share]
                     (kondo/run!
                      {:lint share
                       :cache false
                       ;; `malli.experimental/defn` is a macro clj-kondo does not know defines a
                       ;; var: unless a project's own configuration says so, every function written
                       ;; with it is missing from the analysis. Said here, it never depends on that.
                       :config {:lint-as '{malli.experimental/defn schema.core/defn}
                                ;; the two interop readings are for effect classification
                                ;; alone: a construction or an instance method call is not a var
                                ;; usage, and a process start is often written as one
                                :output {:analysis {:var-definitions      {:meta true}
                                                    :namespace-usages     true
                                                    :var-usages           true
                                                    :java-class-usages    true
                                                    :instance-invocations true}}}}))
        results    (run-shares run (shares paths))
        analysis   (apply merge-with into (map #(update-vals (:analysis %) vec) results))
        unreadable (filter #(= :syntax (:type %)) (mapcat :findings results))]
    (when (seq unreadable)
      (throw (ex-info (str "extraction could not read "
                           (count (distinct (map :filename unreadable))) " file(s): "
                           (->> unreadable
                                (map #(str (:filename %) ":" (:row %) " " (:message %)))
                                distinct
                                (take 3)
                                (str/join "; ")))
                      {:unreadable (vec (distinct (map :filename unreadable)))})))
    analysis))

(defn- alias-ns
  "The namespace an auto-resolved alias reads as, for the extent read below: one PER ALIAS, minted
   under a reserved prefix that no real namespace answers to.

   Distinctness is the whole requirement, and it is not cosmetic. Sending every alias to one
   namespace makes `{::a/id 1 ::b/id 2}` — ordinary Clojure — two copies of one keyword, which the
   reader rejects as a duplicate key; so does `#{::a/x ::b/x}`. That is a read failure this
   extractor CAUSED, on a file that is perfectly readable, and it costs the whole file's extents.
   The distinction matters because the drop-on-failure below is the answer to source this JVM
   genuinely cannot read; it is not a licence to make readable source unreadable.

   It must be a Namespace OBJECT rather than a symbol: `#::alias{…}` resolves through
   `clojure.core/ns-name`, which takes a namespace or a name it can find, and a made-up symbol is
   neither. `create-ns` is the only way to hand back one — hence a real (empty) namespace per
   alias, which is why the prefix is reserved: `p` in the adopter's `[poly :as p]` must not become
   this JVM's `p`. Nothing reads the namespaces; they exist to be distinct and to stringify."
  [alias]
  (create-ns (symbol (str "fukan.extraction.alias." alias))))

(defn read-forms
  "Every top-level form of `file`, read PERMISSIVELY, or nil when the file will not read.

   The one read every positional or form-level reading of adopter source goes through. What makes
   it permissive, and why each binding is there, is `form-extents`' to say, since that is the
   reading the bindings were bought for; a second reader of forms (the Lexicon producer) takes
   the same read rather than a near copy that drifts from it. The VALUES are only as good as a
   reader with none of the adopter's namespaces loaded can make them: an auto-resolved keyword
   comes out under a made-up namespace, a tagged literal as a `tagged-literal`, a reader
   conditional preserved whole. Plain data — a qualified keyword, a vector, a map — is exact."
  [file]
  (try
    (let [rdr (reader-types/indexing-push-back-reader (slurp file))]
      (binding [reader/*alias-map*    alias-ns
                reader/*data-readers* (fn [tag] #(tagged-literal tag %))
                reader/*read-eval*    false]
        (loop [acc []]
          (let [form (reader/read {:eof ::eof :read-cond :preserve} rdr)]
            (if (= ::eof form)
              acc
              (recur (conj acc form)))))))
    (catch Throwable _ nil)))

(defn- form-extents
  "The source extent of every COLLECTION form in `file`, at any nesting depth, as
   `{:line :column :end-line :end-column}` — or nil when the file will not read.

   A method's body has no extent in clj-kondo's analysis — there is no var-definition for a
   defmethod and no end position — so it has to be read. Extents rather than start rows, because
   ownership does not change by ROW: two top-level forms share a line whenever someone writes
   `(defmethod …) (register! …)`, and a nested `(do (defmethod …) (f))` has a sibling that no
   row-granular bound can separate from the method beside it. A form's start AND end, in lines
   and columns, is the only thing that says what is inside it.

   ONLY THE POSITIONS SURVIVE — every value the reader builds is discarded — which is what lets
   this read be PERMISSIVE where an accurate one could not be. It reads the ADOPTER's source,
   whose namespaces are not loaded in this JVM, so nothing here can resolve as that file's own
   reader would. Each BINDING buys back one class of ordinary Clojure that would otherwise throw,
   and a throw costs the WHOLE file's method bodies:

     · every ns alias resolves, each to a DISTINCT namespace of its own (`alias-ns`). `::alias/k`
       and `#::alias{…}` are ordinary Clojure and are `Invalid token` to a reader with no such
       alias — and an alias-ACCURATE map is not purchasable at any price, since `poly` in
       `[poly :as p]` is the adopter's namespace and is not loaded here. The keyword comes out
       wrong and nobody looks at it; what nobody may do is let two aliases come out the SAME,
       because `{::a/id 1 ::b/id 2}` is then a duplicate key and the file is lost.
     · every tagged literal is kept AS a `tagged-literal`, INCLUDING the dotted tags a
       `*default-data-reader-fn*` never sees: `#my.ns.Rec{…}` routes to record construction, which
       is a throw while `*read-eval*` is false. Answering for every tag also spares us the built-in
       readers, which throw on a malformed `#inst`. The wrapper is what keeps the value DISTINCT —
       unwrapping to the bare value collides a tagged literal with an equal untagged one, and
       `#{#inst \"2020-01-01\" \"2020-01-01\"}` is then a `Duplicate key` that costs the whole file.
       The walk descends the wrapper through `:form`, so extents inside one are still collected. (Both this and `*alias-map*` are consulted by INVOCATION, so
       a function answers where the docstring says map — hence the pinned reader in deps.edn.)

   The read OPTION answers a different failure, and a worse-behaved one. A throw is loud and lands
   on the fail-safe below; a PARTIAL read is neither. `:read-cond :preserve` keeps every branch of
   a reader conditional, because the question here is which branch has an EXTENT, not which branch
   this JVM would run — and asking a SELECTING read that question is not possible at any feature
   set, since `:allow` takes whichever arm matches first. The miss would be exactly the silent one
   this seam exists to close: clj-kondo analyses a `.cljc` for both languages, so a `defmethod` in
   the unselected arm still emits its marker and its satisfier node, and only its body goes
   missing — or, spliced, its marker falls to the enclosing form's extent and the node claims that
   form's other members instead. Preserving costs the walk two wrappers to descend through, since
   a preserved conditional — and a tagged literal inside one, which the reader suppresses along
   with it, the binding above stopping at the conditional's edge — is no `coll?`; each carries
   what it wraps on `:form`. It costs the refusal below nothing.

   `*read-eval*` stays false, and that one is a REFUSAL rather than a permission: a `#=(…)` form
   drops the file instead of executing it — preserved conditional or not. This reads adopter
   source, so that is a safety property, not a detail.

   nil on ANY read failure, which is the fail-safe answer: a file whose extents are unknown gets
   no attribution at all, so its method bodies are dropped rather than guessed at."
  [file]
  (letfn [(inside [form]
            ;; what the walk descends into. A preserved reader conditional, and a tagged literal
            ;; read inside one, are opaque wrappers rather than collections — their branches hang
            ;; off `:form`, and stopping at either would lose every extent below it.
            (cond
              (reader-conditional? form) [(:form form)]
              (tagged-literal? form)     [(:form form)]
              (coll? form)               form))
          (extents [form]
            (lazy-cat
             (when-let [m (and (coll? form) (meta form))]
               (when (and (:line m) (:end-line m)) [(select-keys m [:line :column :end-line :end-column])]))
             (mapcat extents (inside form))))]
    (some->> (read-forms file) (into [] (mapcat extents)))))

(defn- within?
  "Is position `[line col]` inside `extent`? End is EXCLUSIVE — the reader reports `:end-column`
   as one past the form's last character — which is what makes two forms sharing a line disjoint
   rather than overlapping at the seam."
  [{:keys [line column end-line end-column]} [l c]]
  (and (or (< line l) (and (= line l) (<= column c)))
       (or (< l end-line) (and (= l end-line) (< c end-column)))))

(defn- innermost
  "The smallest of `extents` containing `pos`, or nil. Smallest = latest start, since a containing
   form always opens at or before the one it contains."
  [extents pos]
  (->> extents
       (filter #(within? % pos))
       (sort-by (juxt :line :column))
       last))

(defn- method-extents
  "`{file [[extent marker]…]}` — the source extent of every `defmethod` form among `var-usages`,
   beside its marker: the smallest read form containing the marker's own position, whatever the
   macro is called locally, because the marker is a direct child of it. Only files that carry a
   method are read, and one that will not read is absent."
  [var-usages]
  (into {}
        (for [[file markers] (group-by :filename (filter :defmethod var-usages))
              :let [exts (form-extents file)]
              :when exts]
          [file (vec (keep (fn [m]
                             (when-let [e (and (:row m) (:col m) (innermost exts [(:row m) (:col m)]))]
                               [e m]))
                           markers))])))

(defn- attribute-defmethod-bodies
  "clj-kondo attributes a call inside a `defmethod` body to `:from-var nil` — a defmethod is not a
   named var, so its body calls have no enclosing var and call-resolution drops them. Stamp each
   such body call with the id of the SATISFIER that wrote it (`owner-of`, a marker → method-id fn),
   so the call lands on the method rather than being lost.

   Attribution is by CONTAINMENT, in a form extent read from the source: `per-file` locates each
   method marker's form (`method-extents`), and a from-var-less usage is that method's body exactly
   when it lies inside that form.

   Containment is what the two weaker bounds this replaces could not express, and both failed the
   same way. START ROWS alone make `(defmethod …) (register! …)` on one line indistinguishable,
   and make a `(do (defmethod …) (f))` sibling look like the method's body. COLUMN alone cannot
   help either, since a top-level form may be indented. Each admitted a call the method never made
   — and since `call-graph` constrains the callee to no namespace, such a call becomes an
   `ns-depends` edge no var of either namespace justifies, in front of a `Band` law that reads that
   graph globally. An extent has no such gap: a form either contains a position or it does not.

   Nesting is handled rather than excluded. `(do (defmethod …))` is legal and emits a satisfier
   node like any other, and its body is its own extent — so it keeps its calls, and its siblings
   inside the same container keep theirs out of it.

   It fails toward DROPPING rather than inventing. A file that will not read is skipped whole and
   its method bodies are lost — the same thing that already happens to every top-level call in a
   file with no methods in it. An invented edge is the other kind of wrong: indistinguishable from
   a real dependency, with nothing for a reader to question it with.

   WHAT IS DECLINED. A from-var-less usage inside NO method's extent is the other side of the same
   test, and it is a class rather than a leftover: it is every call made outside a method, which is
   where registration-style supply lives (`(register-fact-extractor! …)`, `(extend-type …)`). It
   stays unattributed, and that is DECLINED rather than missed — recognising which such call is a
   fulfilment, and of what surface, is FU-36's question, and nothing here mints a fulfils edge from
   anything but a dispatch marker.

   Usages already carrying a `:from-var`, the defmethod headers themselves, methods whose surface
   is not an extracted function (`owner-of` answers nil — the multimethod is a library's, so the
   whole method is outside the project graph), and files with no defmethods pass through untouched
   — as do ROW-LESS usages: clj-kondo emits macroexpansion artifacts (a `some->`'s injected `->`,
   `if`, `let`) with no source position, and a usage with no row cannot be positionally attributed
   to anything. They carry no `:from-var` either, so `call-graph` drops them regardless; passing
   them through is what keeps positional attribution total."
  [var-usages per-file owner-of]
  (mapv (fn [u]
          (if (or (:from-var u) (:defmethod u) (nil? (:row u))
                  (not (contains? per-file (:filename u))))
            u
            (let [pos     [(:row u) (:col u)]
                  holding (filter (fn [[e _]] (within? e pos)) (per-file (:filename u)))
                  [_ m]   (last (sort-by (fn [[e _]] [(:line e) (:column e)]) holding))]
              (if-let [owner (some-> m owner-of)]
                (assoc u ::owner owner)
                ;; inside no method's extent: a call made outside any method, which is the
                ;; registration-supply class this seam declines (FU-36).
                u))))
        var-usages))

(defn- kondo-extent
  "The source extent clj-kondo gives entry `e` — a definition, a call — or nil where it gives none."
  [e]
  (when (and (:row e) (:end-row e))
    {:line (:row e) :column (:col e) :end-line (:end-row e) :end-column (:end-col e)}))

(defn- commented-out
  "`(fn [file [row col]])` → whether that position lies in a `(comment …)` form, which runs never."
  [var-usages]
  (let [by-file (reduce (fn [m u] (if-let [e (and (= 'comment (:name u)) (= 'clojure.core (:to u)) (kondo-extent u))]
                                    (update m (:filename u) (fnil conj []) e)
                                    m))
                        {} var-usages)]
    (fn [file pos]
      (boolean (and (first pos) (some #(within? % pos) (by-file file)))))))

(defn- usage-holder
  "`(fn [usage])` → the id of what performs the call `usage` of the attributed usages is, or nil: the
   extracted function writing it, by `key->id`; else the method (`::owner`); else the namespace whose
   own form it is — a value's definition, a top-level call, a method on a library's multimethod —
   unless `commented?` it out."
  [key->id commented?]
  (fn [{:keys [from from-var filename row col] ::keys [owner]}]
    (or (when from-var (key->id [(str from) (str from-var)]))
        owner
        (when (and from (not (commented? filename [row col])))
          (str from)))))

(defn- position-holder
  "`(fn [file [row col]])` → `[holder definition]` of the analysis entries that name no enclosing var
   — Java interop usages: the id of what performs what is written there, as `usage-holder` has it, and
   the definition holding the position — the innermost function, else the innermost of the rest, as a
   function answers for what it defines — or the namespace itself for a form that defines nothing.
   Extents are clj-kondo's own for each of `vdefs`, and `per-file`'s (`method-extents`) for each
   method, whose id `method-id` gives by its marker. nil where nothing holds it: a file of no
   namespace, or a form `commented?` out."
  [namespace-definitions vdefs per-file key->id method-id commented?]
  (let [by-file (reduce (fn [m [file e]] (update m file (fnil conj []) e))
                        {}
                        (concat
                         (for [v vdefs :let [e (kondo-extent v), k [(str (:ns v)) (str (:name v))]] :when e]
                           [(:filename v) (assoc e ::held [(or (key->id k) (first k)) k])])
                         (for [[file ms] per-file, [e m] ms]
                           [file (assoc e ::held [(or (method-id m) (str (:from m))) [(:row m) (:col m) file]])])))
        nses    (group-by :filename namespace-definitions)
        ns-at   (fn [file [row _]]
                  (some->> (nses file) (filter #(<= (or (:row %) 0) row)) (sort-by :row) last :name str))]
    (fn [file pos]
      (let [[holder _ :as held] (or (::held (innermost (filter #(str/includes? (first (::held %)) "/") (by-file file)) pos))
                                    (::held (innermost (by-file file) pos))
                                    (when-let [n (ns-at file pos)] [n n]))]
        ;; a function's own effects are read as they always were, commented out or not
        (when (and holder (or (str/includes? holder "/") (not (commented? file pos))))
          held)))))

(defn- call-graph
  "The intra-project call graph as `{caller-id [callee-op-id…]}` over the natural-key ids, from the
   (defmethod-attributed) clj-kondo var-usages. `key->id` maps a `[ns name]` pair to its op id (nil
   if the pair is not an extracted Operation); a usage is an edge iff BOTH endpoints resolve and
   differ (self-calls dropped).

   A caller is either a var — resolved through `key->id` — or a SATISFIER, whose id
   `attribute-defmethod-bodies` stamped on the usage because it has no var to resolve through. A
   `defmulti` extracts as an ordinary Operation, so calls THROUGH it are ordinary edges; calls
   inside its methods' bodies are not its, and belong to the methods."
  [attributed key->id]
  (->> attributed
       (keep (fn [{:keys [from from-var to name] :as u}]
               (when (and to name)
                 (let [c (or (::owner u) (when from-var (key->id [(str from) (str from-var)])))
                       e (key->id [(str to) (str name)])]
                   (when (and c e (not= c e)) [c e])))))
       distinct
       (reduce (fn [m [c e]] (update m c (fnil conj []) e)) {})))

(defn- own-names
  "What each form names, one row per usage among `attributed` (the usages with their method owners)
   of a function of the project or a value of the form's own namespace: `:ns`, the form's; the function `:holder` writing it, by id — the enclosing function, or
   the multimethod a method of the same namespace supplies (`own-surface`, method id → function id)
   — nil when the form is the namespace's own; the `:value` writing it; and what it names, the value
   it `:reads` or the function, of any namespace, it `:uses`. A value is a var of `values`, by its
   `[ns name]`: one that is no function."
  [attributed key->id values own-surface]
  (for [{:keys [from from-var to name] :as u} attributed
        :when (and to name (not (:defmethod u)))
        :let  [k     [(str to) (str name)]
               by    (when from-var [(str from) (str from-var)])
               reads (when (= (str from) (str to)) (values k))
               uses  (key->id k)]
        :when (or reads uses)]
    {:ns     (str from)
     :holder (or (some-> by key->id) (some-> (::owner u) own-surface))
     :value  (values by)
     :reads  reads
     :uses   uses}))

(defn- values-within
  "`(fn [value] #{value…})` — `value` and the values it reads in turn, from the rows of `own-names`."
  [names]
  (let [reads (reduce (fn [m {:keys [value reads]}]
                        (cond-> m (and value reads) (update value (fnil conj #{}) reads)))
                      {} names)]
    (memoize (fn [v]
               (loop [seen #{v} todo [v]]
                 (if-let [x (peek todo)]
                   (let [nxt (remove seen (reads x))]
                     (recur (into seen nxt) (into (pop todo) nxt)))
                   seen))))))

(defn- own-uses
  "`{id [fn-id…]}` — the private functions that a node reaches by naming them where no function
   calls them, which is where `call-graph` has no edge. They are its own namespace's or another's,
   which its var puts within reach (`#'other/f`):

     · the NAMESPACE, by its id, through its own forms — those that are no function's definition and
       no method of a function it defines itself, the forms `own-text` digests: a value (a table of
       handlers, a component built by a call), a top-level registration, a type's inline methods, a
       method supplying another namespace's multimethod;
     · a FUNCTION, by its id, through the values of its namespace it reads, and those they read in
       turn. A value is no node here and realizes nothing, so what it holds is the business of
       whoever reads it, public or not. A multimethod reads what its namespace's methods for it do.

   Private ones only: a public function is an operation of its own, read by the claims about it.
   Said from the using form's file alone (a tree is read by several runs, `analyze`); that a function
   is private comes from the definitions, merged over all of them. `names` are the rows of
   `own-names`, `within` is `values-within` over them, `private` the ids of the private functions."
  [names within private]
  (let [conj* (fnil conj (sorted-set))
        held  (reduce (fn [m {:keys [value uses]}]
                        (cond-> m (and value (private uses)) (update value conj* uses)))
                      {} names)]
    (-> (reduce (fn [m {:keys [ns holder reads uses]}]
                  (cond
                    (and holder reads)                (reduce #(update %1 holder conj* %2) m
                                                              (disj (into #{} (mapcat held) (within reads)) holder))
                    (and (private uses) (not holder)) (update m ns conj* uses)
                    :else                             m))
                {} names)
        (update-vals vec))))

(def ^:private runs-later
  "The forms whose body runs when something calls it, not where it is written."
  #{'fn 'fn* 'reify})

(defn- made-with
  "`(fn [definition])` → the qualified names of what a definition that is no function calls as it is
   made, from the usages its text holds. One inside a function it holds (`runs-later`) is none:
   `(def f (fn [] (atom nil)))` keeps nothing. Neither is a function handed on without a call, nor a
   macro or a special form, but for a macro that makes state (`clj-variable/makes-state?`)."
  [var-usages java-class-usages]
  (let [by-var  (group-by (juxt (comp str :from) (comp str :from-var)) (filter :from-var var-usages))
        by-file (group-by :filename (filter :row java-class-usages))]
    (fn [{:keys [ns name filename] :as definition}]
      (let [usages (by-var [(str ns) (str name)])
            later  (keep #(when (and (= 'clojure.core (:to %)) (runs-later (:name %))) (kondo-extent %)) usages)
            now?   (fn [{:keys [row col]}] (and row (not-any? #(within? % [row col]) later)))
            whole  (kondo-extent definition)]
        (into (sorted-set)
              (concat (for [u usages
                            :let  [callee (str (:to u) "/" (:name u))]
                            :when (and (:arity u) (now? u)
                                       (or (clj-variable/makes-state? callee)
                                           (not (or (:macro u) (special-symbol? (:name u))))))]
                        callee)
                      (for [u (by-file filename)
                            :let  [built (clj-effect/constructs? u)]
                            :when (and (or (:call u) built) whole (within? whole [(:row u) (:col u)]) (now? u))]
                        (str (:class u) "/" (if built "new" (:method-name u))))))))))

(defn- kept
  "`{\"ns/name\" {:ns :dynamic :made-with}}` — every var of `var-definitions` that keeps something while
   the program runs: a `defonce`, made once and kept over reloads, a `^:dynamic` one, rebound for a
   call, and a `def` made by what makes state (`clj-variable/makes-state?`)."
  [var-definitions made-with]
  (into {} (for [{:keys [ns name defined-by meta] :as v} var-definitions
                 :let  [once?   (= 'clojure.core/defonce defined-by)
                        def?    (contains? #{'clojure.core/def 'schema.core/def} defined-by)
                        dynamic (boolean (:dynamic meta))
                        makers  (when (or once? def?) (made-with v))]
                 :when (or once? dynamic (some clj-variable/makes-state? makers))]
             [(str ns "/" name) {:ns (str ns) :dynamic dynamic :made-with (vec makers)}])))

(defn- variable-reads
  "`{id [\"ns/name\"…]}` — the variables (`variables`, those of `kept`, by `[ns name]`) each function and each
   method names, in any namespace of the project: in its own form, or through a value of its namespace
   it reads and those that reads in turn (`within`), as a table of handlers does. What a variable is
   made from is read by whoever loads the file, not by who reads the variable. A form that is no
   function's, no method's and no value's is not in the answer."
  [attributed key->id variables within]
  (let [conj*    (fnil conj (sorted-set))
        named    (fn [{:keys [to name]}] [(str to) (str name)])
        writer   (fn [{:keys [from from-var]}] (when from-var [(str from) (str from-var)]))
        usages   (filter (every-pred :to :name) attributed)
        by-value (reduce (fn [m u]
                           (let [k (named u), by (writer u)]
                             (cond-> m
                               (and by (variables k) (not (variables by)) (not (key->id by)))
                               (update by conj* (str/join "/" k)))))
                         {} usages)]
    (-> (reduce (fn [m {:keys [from to] :as u}]
                  (let [k  (named u)
                        id (or (some-> (writer u) key->id) (::owner u))]
                    (cond
                      (nil? id)               m
                      (variables k)           (update m id conj* (str/join "/" k))
                      (= (str from) (str to)) (reduce #(update %1 id conj* %2) m (mapcat by-value (within k)))
                      :else                   m)))
                {} usages)
        (update-vals vec))))

(defn- requires
  "`{namespace [namespace…]}` — what each `ns` form requires among the project's own namespaces
   `project`, sorted, from clj-kondo's namespace-usages. An alias taken without loading
   (`:as-alias`) counts: its keywords are still the other namespace's words."
  [namespace-usages project]
  (-> (reduce (fn [m {:keys [from to]}]
                (let [from (str from) to (str to)]
                  (cond-> m (and (project to) (not= from to)) (update from (fnil conj (sorted-set)) to))))
              {} namespace-usages)
      (update-vals vec)))

(defn- satisfiers
  "The satisfier descriptors for every `defmethod` marker in `var-usages`, as `{marker →
   {:id :ns :surface :dispatch}}`. The KEY is the marker usage-map itself, so positional
   attribution — which finds a marker, not a row — can look one up directly. (Two markers are
   equal as maps only if they share a file and a position, so they are the same defmethod.)

   A method whose surface is NOT an extracted function is DROPPED: the multimethod belongs to a
   library, so the surface has no node to point at, and the same intra-project rule that keeps
   library calls out of the `:calls` graph keeps its methods out of the fulfilment graph. A
   `Method` with a dangling `:fulfils` would offend its own cardinality law for no reason a reader
   could act on."
  [var-usages key->id]
  (into {}
        (for [m     (filter :defmethod var-usages)
              :let  [sid (key->id [(str (:to m)) (str (:name m))])]
              :when sid
              :let  [impl-ns (str (:from m))]]
          [m {:id       (clj-method/method-id sid (:dispatch-val-str m) impl-ns)
              :ns       impl-ns
              :surface  sid
              :dispatch (:dispatch-val-str m)}])))

(defn- inline-signatures
  "`[ns-string name-string]` → the signature written inline in the function's own form, for
   every var definition in `vdefs` that clj-kondo reports as likened to `schema.core/defn` and
   whose form is in fact a `malli.experimental` one. Only files holding such a definition are
   read. The head is checked against the file's own require of `malli.experimental`: plumatic
   schema's `defn` writes `:-` too, and its annotations are not malli."
  [vdefs]
  (into {}
        (for [[file vs] (group-by :filename (filter #(= 'schema.core/defn (:defined-by %)) vdefs))
              :let [forms (read-forms file)]
              :when forms
              :let [alias (->> (tree-seq coll? seq (some #(when (and (seq? %) (= 'ns (first %))) %) forms))
                               (some #(when (and (vector? %) (= 'malli.experimental (first %)))
                                        (:as (apply hash-map (rest %))))))
                    heads (cond-> #{"malli.experimental"} alias (conj (str alias)))
                    at    (into {} (for [f (tree-seq coll? seq forms)
                                         :when (and (seq? f) (:line (meta f)))]
                                     [[(:line (meta f)) (:column (meta f))] f]))]
              v vs
              :let [form (at [(:row v) (:col v)])
                    head (first form)
                    sig  (when (and (symbol? head) (heads (namespace head))
                                    (= "defn" (name head)))
                           (clj-operation/inline-signature form))]
              :when sig]
          [[(str (:ns v)) (str (:name v))] sig])))

;; ── source digests: what the text of a definition is, as a fact ──────────────

(defn- text-digest
  "The SHA-256 of `text`, as lowercase hex."
  [^String text]
  (let [bs (.digest (java.security.MessageDigest/getInstance "SHA-256") (.getBytes text "UTF-8"))]
    (apply str (map #(format "%02x" %) bs))))

(defn- form-text
  "The source text of the form clj-kondo places at `row`/`col` … `end-row`/`end-col` (1-based,
   the end column exclusive) among `lines`, or nil when the extent is not in them. The text only:
   a definition moving down its file is the same text."
  [lines {:keys [row col end-row end-col]}]
  (when (and row col end-row end-col (<= 1 row end-row (count lines)))
    (let [clip (fn [^String l from to] (subs l (min from (count l)) (min (max from to) (count l))))]
      (if (= row end-row)
        (clip (lines (dec row)) (dec col) (dec end-col))
        (str/join "\n" (concat [(clip (lines (dec row)) (dec col) Integer/MAX_VALUE)]
                               (subvec lines row (dec end-row))
                               [(clip (lines (dec end-row)) 0 (dec end-col))]))))))

(def ^:private documented-heads
  "The definition heads whose third element, when a string followed by more, is a docstring."
  #{"defn" "defn-" "defmacro" "defmulti" "def" "defprotocol" "ns"})

(defn- undocumented
  "`form` without its docstring or its `:doc` attribute, when it is a definition that can carry one."
  [form]
  (let [head (when (seq? form) (first form))]
    (if (and (symbol? head) (documented-heads (name head)))
      (let [[h nm & more] form
            more (if (and (string? (first more)) (next more)) (rest more) more)
            more (if (map? (first more))
                   (let [m (dissoc (first more) :doc)] (if (seq m) (cons m (rest more)) (rest more)))
                   more)]
        (list* h nm more))
      form)))

(defn- read-text
  "Every top-level form of `text`, read as `read-forms` reads a file, or nil when it will not read."
  [^String text]
  (try
    (let [rdr (reader-types/string-push-back-reader text)]
      (binding [reader/*alias-map*    alias-ns
                reader/*data-readers* (fn [tag] #(tagged-literal tag %))
                reader/*read-eval*    false]
        (loop [acc []]
          (let [form (reader/read {:eof ::eof :read-cond :preserve} rdr)]
            (if (= ::eof form) acc (recur (conj acc form)))))))
    (catch Throwable _ nil)))

(defn- definition-text
  "What a digest is taken over: the forms of `text` READ (permissively, as `read-forms` reads) and
   printed back without a definition's docstring, its `:doc` attribute or any metadata — so
   rewording a docstring, reflowing whitespace or editing a comment does not move it, and a change
   to what the code DOES does. `text` itself when it will not read."
  [^String text]
  (if-let [forms (seq (read-text text))]
    (binding [*print-meta* false]
      (str/join "\n" (map (comp printed undocumented) forms)))
    text))

(defn- own-text
  "`text`'s top-level forms but the defining forms of the functions `defined?` names (a predicate of
   the name string a form defines), printed as `definition-text` prints them — what a namespace
   holds of its own: its `ns` form (what it requires), and every form that defines nothing extracted
   as a node of its own (a constant, a top-level side effect). `text` itself when it will not read."
  [^String text defined?]
  (if-let [forms (seq (read-text text))]
    (binding [*print-meta* false]
      (letfn [(defines? [f]
                (cond
                  (reader-conditional? f) (let [branches (take-nth 2 (rest (:form f)))]
                                            (and (seq branches) (every? defines? branches)))
                  ;; a definition names what it defines without a namespace: `(defmethod other/f …)`
                  ;; is no form of this namespace's own `f`
                  :else (and (seq? f) (symbol? (first f)) (symbol? (second f)) (nil? (namespace (second f)))
                             (defined? (name (second f))))))]
        (str/join "\n" (for [f forms :when (not (defines? f))]
                         (printed (undocumented f))))))
    text))

(defn- own-methods
  "The `defmethod` forms of `per-file` (`method-extents`) whose multimethod is a function of the
   namespace writing them (`own?`, of a marker), each as a defining form of that function: what
   `source-digests` takes. A multimethod's own dispatch says nothing of what it does — its methods
   do — so its text without them stands still while its behaviour changes. A method supplying
   ANOTHER namespace's function is not that function's text; it is among its own namespace's forms
   (`own-text`)."
  [per-file own?]
  (for [[_ ms] per-file, [e m] ms :when (own? m)]
    {:ns (:from m) :name (:name m) :filename (:filename m)
     :row (:line e) :col (:column e) :end-row (:end-line e) :end-col (:end-column e)}))

(defn- read-values
  "The defining forms of the values each function reads, as forms of that function — what
   `source-digests` takes, as `own-methods` gives it the methods. A value is no node, so a change to
   one — a limit, a table — would otherwise be seen only by who reads the whole namespace. `names`
   are the rows of `own-names`, `within` is `values-within` over them, `id->key` the `[ns name]` of a
   function id. Every form of a function that reads one is given, its own among them, so a digest
   over them (`definition-digests`) is that function's text with its values'."
  [var-defs names within id->key]
  (let [forms (group-by (juxt (comp str :ns) (comp str :name)) var-defs)
        read  (reduce (fn [m {:keys [holder reads]}]
                        (cond-> m (and holder reads) (update holder (fnil into #{}) (within reads))))
                      {} names)]
    (for [[id vs] read
          :let [k (id->key id)]
          form (concat (forms k) (mapcat forms vs))]
      (assoc form :ns (first k) :name (second k)))))

(defn- definition-digests
  "`{[ns-string name-string] digest}` — the SHA-256 of each name's defining forms among `var-defs`,
   in filename then source order, each once, read from `lines` (file → its lines)."
  [var-defs lines]
  (into {} (for [[k vs] (group-by (juxt (comp str :ns) (comp str :name)) var-defs)
                 ;; EVERY defining form of one name (a `.cljc`'s reader-conditional
                 ;; branches, a redefinition) in source order, each once — a `.cljc` form both
                 ;; languages report is one text
                 :let [ts (->> vs
                               (map (fn [v] [[(:filename v) (:row v) (:col v)] v]))
                               (into (sorted-map))
                               vals
                               (keep #(some-> (lines (:filename %)) (form-text %) definition-text)))]
                 :when (seq ts)]
             [k (text-digest (str/join "\u0000" ts))])))

(defn- source-digests
  "`{:fn {[ns-string name-string] digest} :ns {ns-string digest}}` — the SHA-256 of each var's
   defining forms (every one of `var-defs` under its name, whatever macro wrote it — a multimethod's
   own methods among them, `own-methods` — in filename then source order) and of each namespace's OWN forms (`own-text`: its file's forms but those defining
   a function in `fn-defs`, which carries a digest of its own), each read, without docstrings
   (several files, as a `.clj` beside a `.cljs`, hashed in filename order). Positions order the
   texts but are not hashed, so editing one function's body moves exactly that function's digest
   — not its namespace's, which moves with what the namespace requires, the forms it holds outside
   every function, and (through the node's own digest) which functions it holds.

   `:fn-read` is the same for each function that reads a value of its namespace, over its forms and
   those values' (`read-defs`, from `read-values`): what the function's text is to a judge of it."
  [namespace-definitions var-defs fn-defs read-defs]
  (let [texts (memoize (fn [file] (try (slurp file) (catch Exception _ nil))))
        lines (memoize (fn [file] (some-> (texts file) (str/split #"\n" -1) vec)))
        files (reduce (fn [m {:keys [name filename]}] (update m (str name) (fnil conj #{}) filename))
                      {}
                      (concat namespace-definitions
                              (map (fn [v] {:name (:ns v) :filename (:filename v)}) var-defs)))]
    {:fn (definition-digests var-defs lines)
     :fn-read (definition-digests read-defs lines)
     :ns (let [fns (reduce (fn [m v] (update m (str (:ns v)) (fnil conj #{}) (str (:name v)))) {} fn-defs)]
           (into {} (for [[n fs] files
                          :let [ts (keep #(some-> (texts %) (own-text (get fns n #{}))) (sort fs))]
                          :when (seq ts)]
                      [n (text-digest (str/join "\u0000" ts))])))}))

(defn- with-source-digest
  "`iv` carrying `digest` as its `:digest/source` — a producer fact outside `:val/`, read by no law
   and no print-dual, which the node's own `:digest/self` then covers. Where `read` is given, the
   digest over what the function reads as well, it is that one, and `digest` goes along as
   `:digest/source-before`: what a record traced before values counted names, still current."
  ([iv digest] (with-source-digest iv digest nil))
  ([iv digest read]
   (cond
     (and digest read (not= digest read)) (update iv :scalars assoc :digest/source read :digest/source-before digest)
     digest                               (update iv :scalars assoc :digest/source digest)
     :else                                iv)))

(defn extract-roots
  "The engine-agnostic extraction FACTS over the Clojure source under `paths`: `{:roots [[id
   InstanceValue]…]}`. Every extracted entity is a FLAT root with a natural-key id — `\"ns\"` for a
   Module, `\"ns/op\"` for an Operation, `\"ns/op[dispatch]@impl-ns\"` for a satisfier — and
   cross-references are `substrate/Ref`s by that id: a Module's `:child` points at the ids of the
   functions AND methods it owns, a caller's `:calls` at its callees' op ids (resolved by
   `call-graph`), a function's and a namespace's `:uses` at the private functions they reach without a call (`own-uses`), a
   function's and a method's `:reads-variable` at the variables they read (`variable-reads`), a
   method's `:fulfils` at its surface's. So the native Cozo build's ONE assembler
   links the whole graph the same way it links authored var-refs (dedup by id), with no post-build
   eid-arithmetic pass.

   Operations carry their DIRECT effects; a defmulti is a polymorphic Operation. So does a method,
   and a namespace those of its own forms (`usage-holder`, `position-holder`): every effect the
   source writes outside a `(comment …)` is some node's. The build stamps stratum provenance at the
   merge (`stamp-stratum`)."
  [paths]
  (let [{:keys [namespace-definitions namespace-usages var-definitions var-usages
                java-class-usages instance-invocations]} (analyze paths)
        fn-defs      (filter #(clj-operation/fn-defining (:defined-by %)) var-definitions)
        ops-by-ns    (group-by :ns fn-defs)
        module-names (distinct (concat (map :name namespace-definitions)
                                       (keys ops-by-ns)))
        required     (requires namespace-usages (into #{} (map str) module-names))
        inline-sigs  (inline-signatures var-definitions)
        ;; EVERY var definition, not only the ones `fn-defining` keeps: a form defining an extracted
        ;; function's name under another macro (a `.cljc`'s `cljs.core/defn` branch) is its text too
        op-id        (fn [mname nm] (str mname "/" nm))
        by-key       (into {} (for [[mname vs] ops-by-ns, v vs]
                                [[(str mname) (str (:name v))] (op-id mname (:name v))]))
        by-marker    (satisfiers var-usages by-key)
        methods      (method-extents var-usages)
        own-marker?  (fn [m] (and (by-marker m) (= (str (:from m)) (str (:to m)))))
        attributed   (attribute-defmethod-bodies var-usages methods (comp :id by-marker))
        calls        (call-graph attributed by-key)
        commented?   (commented-out var-usages)
        effects      (merge-with into
                                 (clj-effect/op-effects attributed (usage-holder by-key commented?))
                                 (clj-effect/op-interop-effects
                                  java-class-usages instance-invocations
                                  (position-holder namespace-definitions var-definitions methods by-key
                                                   (comp :id by-marker) commented?)))
        names        (own-names attributed by-key
                                (into #{} (comp (map (juxt (comp str :ns) (comp str :name))) (remove by-key))
                                      var-definitions)
                                (into {} (keep (fn [[m s]] (when (own-marker? m) [(:id s) (:surface s)]))) by-marker))
        within       (values-within names)
        defining     (concat var-definitions (own-methods methods own-marker?))
        src-digests  (source-digests namespace-definitions
                                     defining fn-defs
                                     (read-values defining names within (set/map-invert by-key)))
        uses         (own-uses names within
                               (into #{} (keep #(when (:private %) (op-id (:ns %) (:name %)))) fn-defs))
        keeps        (kept var-definitions (made-with var-usages java-class-usages))
        variables    (variable-reads attributed by-key
                                     (into #{} (map (fn [[q v]] [(:ns v) (subs q (inc (count (:ns v))))])) keeps)
                                     within)
        ;; `distinct` because a duplicate `defmethod` in one file is two markers for ONE satisfier
        ;; (the triple is the same), and a namespace must not list it twice among its members
        sats-by-ns   (group-by :ns (distinct (vals by-marker)))
        per-module   (for [mname module-names
                           :let [op-roots (for [v (ops-by-ns mname)
                                                :let [oid  (op-id mname (:name v))
                                                      effs (cond-> (get effects oid)
                                                             (:observational (:meta v)) clj-effect/unobserved)]]
                                            [oid (-> (clj-operation/extract-operation
                                                      v effs (get calls oid) (get uses oid) (get variables oid)
                                                      (get inline-sigs [(str mname) (str (:name v))]))
                                                     (with-source-digest
                                                       (get-in src-digests [:fn [(str mname) (str (:name v))]])
                                                       (get-in src-digests [:fn-read [(str mname) (str (:name v))]])))])
                                 sat-roots (for [{:keys [id surface dispatch]} (sats-by-ns (str mname))]
                                             [id (clj-method/extract-method
                                                  id surface dispatch (get effects id) (get calls id) (get variables id))])
                                 members  (concat op-roots sat-roots)]]
                       {:module [(str mname) (with-source-digest
                                               (clj-module/extract-module mname (mapv first members) (required (str mname))
                                                                          (uses (str mname)) (get effects (str mname)))
                                               (get-in src-digests [:ns (str mname)]))]
                        :ops    members})]
    {:roots (vec (concat (map :module per-module)
                         (mapcat :ops per-module)
                         (for [[qualified v] (sort-by key keeps)]
                           [(clj-variable/variable-id qualified)
                            (clj-variable/extract-variable qualified (:ns v) v)])))}))
