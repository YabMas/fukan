(ns fukan.cli
  "The non-REPL entry: what the REPL cockpit does, for a PROGRAM reading it.

   The REPL's helpers print for a human who has the model open. A consuming project has neither
   — an agent harness composing a briefing, a landing gate, a review stage — and every one of
   them would otherwise reach past this into `law/check` and re-derive what fukan already says.

   Four verbs, because a reader arrives with four different questions:

     describe   what has this project DECLARED?    — the design, as its authored forms
     check      does the code still OBEY it?       — the violations, as data
     report     how far from obeying is this part? — the counts, and never a verdict
     elements   what are the declared things?      — each one as data, with its code twin
     liveness   which claims are live, due or moot? — the fabric's calculus over a ledger
     domain     what does the domain declare, and how much of it does the code speak? — the
                Lexicon readings, as data
     retrace    what did the ledger say of what has since MOVED? — its records copied to the
                new ids, ready to append

   and three for LOOKING at the declaration rather than judging against it:

     view       one view of it — the graph, an image, and the address that shows it in an explorer
     selection  the selection language, for this model — every example in it was run
     explore    the declared design, as a browser explorer — until the process is killed

   Usage:
     clojure -M:fukan -m fukan.cli describe [--spec-dirs canvas] [--format index|prose|forms]
                                            [--select '[(Band ?n)]']
     clojure -M:fukan -m fukan.cli check --src src[,path…] [--spec-dirs canvas] [--format edn|text]
     clojure -M:fukan -m fukan.cli report --src src[,path…] [--spec-dirs canvas]
                                          [--format count|edn|text] [--select '[(Band ?n)]']
     clojure -M:fukan -m fukan.cli elements --src src[,path…] [--spec-dirs canvas] [--select '[(Module ?n)]']
     clojure -M:fukan -m fukan.cli view --nest child [--link may-depend] [--select '[(Band ?n)]']
                                        [--open '[[\"id\"]]'] [--unplaced 1] [--root id]
                                        [--plane domain] [--spec-dirs canvas] [--out view.png]
                                        [--explorer http://localhost:7410/]
     clojure -M:fukan -m fukan.cli selection [--spec-dirs canvas]
     clojure -M:fukan -m fukan.cli liveness [--src src[,path…]] [--spec-dirs canvas] --ledger <file>[,<file>…] [--facts <plane>=<file> …]
                                            [--changed <id>[,<id>…]] [--format edn|text]
     clojure -M:fukan -m fukan.cli explore [--spec-dirs canvas] [--port 7410] [--plane domain]
     clojure -M:fukan -m fukan.cli domain --src src[,path…] [--spec-dirs canvas] [--format edn|text]
     clojure -M:fukan -m fukan.cli retrace [--spec-dirs canvas] --ledger <file>[,<file>…]
                                           --rename <old id>=<new id>[,…]

   Several questions of one model are one invocation. `--src` and `--spec-dirs` name the MODEL, so
   they come once, before the first verb; every other flag shapes the question whose verb it
   follows; and the model is built once for all of them:

     clojure -M:fukan -m fukan.cli --src src --spec-dirs canvas check elements --select '[(Band ?n)]'

   Each question reads the part of the model it needs — `describe` the declaration alone, `check`
   the declaration and the code — so a model flag a verb does not consume is not refused there, as
   it is when written after that verb. Asked several, the answer is an EDN vector, one entry per
   question, `{:asked :code :out}` (and `:error`), each exactly what that question asked alone
   answers; the exit code is the worst of theirs, so a harness cannot read 0 off a run one of whose
   questions was undecidable. A model flag after a verb is refused when several are asked — one
   invocation is one model — and `view` and `explore` are asked alone. One question may still
   carry its model flags after its verb, as it always could.

   Every verb also takes `--stats <file>`, and writes there, as EDN, what the run cost: its phases'
   wall clock, every law's (`:laws`, with its rows and outcome), each held relation's, the
   slowest queries by their entry rule, the model's size, and the exit code — written for an
   UNDECIDABLE run too, which is when it is needed. Rows are the figure to compare across runs;
   milliseconds move with the machine (`fukan.cozo.db/with-stats`).

   `view` composes a view on the fly, with no server running. `--nest`, `--link`, `--select`,
   `--open`, `--unplaced`, `--root` and `--plane` are the explorer's own graph-request parameters, each as a
   flag and in the same encoding, and they are handed to the explorer's own answer as given: a
   view asked here and one asked of a running explorer are parsed and refused by the same code.
   The answer on stdout is `{:address :graph :image}`. `:address` opens the same view in the
   explorer at `--explorer`. `--out` writes the view's drawing as a PNG at that path and as SVG
   beside it, and `:image` then says where and how many pixels: an image is not scaled to fit, so
   a view too large to read is narrowed by asking for less — `--root`, `--select`, fewer `--open`
   paths. A request the explorer refuses is undecidable, with its reason on stderr. A view of the
   declared design reads no code; given `--plane`, the model is built with the planes the
   project's producers read from `src` as well, and the view draws the plane it names.

   `liveness` reads the fabric tier (`fukan.fabric`) — loaded only when this verb runs — over the
   ledger files `--ledger` names (repeat the flag, or separate files with commas): per wanted node,
   live, due or moot, and for a due one whether it is a root cause and why; then the units and the
   flags. `--src` is optional and has no default here: without it the model holds no code, and a
   claim that reads code is reported unread rather than due. Being due is normal, and so it answers
   1 when anything is due or a flag is raised — and 2, as everywhere, when it could not decide.
   The answer carries `:digests-with-doc` beside `:digests`: for each node whose digest with its
   docstring differs from its own, that digest, at which a record traced before docstrings left
   digests is current too. The answer carries `:digests`, the current digest of every node a ledger record can name, so a
   harness writes its traces from the same reading. `--facts <plane>=<file>` (repeatable) puts the
   nodes a facts file describes on that plane
   (`fukan.fabric.facts`): what the fabric reads that lives in neither the canvas nor the code, such
   as a workstream's intent, written by whoever keeps it. `--changed <id>[,<id>…]` (repeatable)
   asks what a change to those elements puts at stake — the claims, the arguments resting on them,
   what those serve, the decisions behind them — and the answer carries it as `:at-stake`
   (`fukan.fabric.liveness/at-stake`); the exit code is the reading's, whatever is at stake.

   `domain` answers the Lexicon producer's readings over `--src` (a root, or several paths
   comma-separated, as `liveness` takes them): the vocabularies, the domain map, the context map,
   the footprint, the languages, the translators, the unread claims, and how much of each
   vocabulary is spoken (`coverage`, and its gaps as `unspoken`). Every set is printed as a sorted
   vector, so two runs over one tree print the same text. It READS and never judges: it answers 0
   whatever it finds, and a project declaring no vocabulary answers the same keys, empty. Only a
   `--src` naming nothing that exists is refused — undecidable, since an empty answer would then
   read as `declares no domain` when nothing had looked.

   `retrace` carries a ledger across a RENAME: a node whose declaration moved — a clause written
   into its owner's form, an element moved to another file — has another id, and every record
   naming the old one would read as about nothing. Given `--ledger` and `--rename <old>=<new>`, it
   prints a copy of each record naming an old id, naming the new one instead, in the ledger's own
   format, for the caller to append (`fukan.fabric.ledger/carried`). A copy is not a new verdict
   or acceptance, and its id names the record it copies; whether it is current is the reading's
   to say, as for any record. A node that RELATES to one that moved — an argument resting on a
   claim — has another digest too, its content otherwise the same, so the declaration under
   `--spec-dirs` is read for what each such node's digest was before the rename, and a record
   traced at that is copied traced at what it is now. It reads no code and no ledger into a model,
   and answers 0.

   `selection` prints what `--select` may say — the clause forms, the attributes, sorts and
   relations of THIS model, and worked selections built from them, each one run before it was
   printed. It is generated, so it cannot describe a language the engine no longer speaks.

   `explore` is the cockpit's `(explore)` for a program that holds no REPL — a dashboard embedding
   the explorer beside its own pages. It builds the DECLARED design once, as `describe` does, serves
   it, and prints ONE line, `fukan explorer: http://localhost:<port>/`, to stdout once it is
   listening; that line is the readiness signal, and the only stdout the verb ever writes. It then
   blocks until killed, so a design edited after it started is served only by a new process.
   `--plane` builds the model with the producers' planes as well, read from `src`, and refuses —
   undecidable, serving nothing — when the model holds no plane of that name; the page then
   offers the planes and draws the one it asks for.
   `--port 0` takes any free port, which is how a caller running several avoids choosing one — the
   printed line says which it got. A model that will not build exits 2, like any other verb.

   `elements` is the one answer shaped for a program to JOIN on rather than to read: every authored
   element with its sort, a digest of its declaration, and — for one whose module pairs with code —
   the namespace and source file it pairs with. A consumer holding its own records about those
   elements resolves them against this, and learns that one moved when its digest or its file
   does, without parsing a model. It is not a verdict and never answers 1.

   `check` and `report` ask the same question of the same whole-model check and do opposite things
   with the answer, and the split is the point. You may scope a report; you may not scope a
   verdict. A `check` narrowed to a region would read green while violations sat outside it, so
   `check` takes no `--select` and `report` never answers 1 — a project mid-migration can run it
   in CI, print the number, and not fail the build until the number is zero.

   `report` partitions violation ROWS three ways — in scope, out of scope, and the rows a
   node-selection cannot adjudicate — and the three sum to the whole. A count that quietly dropped
   what it could not decide would be a scoped verdict wearing a report's clothes.

   A selection names the OFFENDERS, which for most laws are the elements rather than the grouping
   they sit in. So scoping to a region means selecting that region's CONTENTS — the same
   composition `describe --select` takes, and the reason `path` is in the language:

     --select '[(path ?m [:+ :child] ?n) (Module ?m) (named ?m \"infra-model\")]'

   `[(Module ?n) (named ?n \"infra-model\")]` selects the module NODE, and no law reports a module
   as its offender, so it counts nothing.

   `describe --format index` is the way IN: the sorts, their counts, and the selection that
   fetches each. A reader who has to read everything to find out what to read has not been given
   one, and `--select '[(Band ?n)]'` presupposes knowing a Band exists.

   `describe` takes `--select` — datalog `:where` clauses binding `?n` — because a whole design
   is the right answer only while a project has a small one. Asking for `[(Band ?n)]` yields the
   architecture without the element detail underneath it, and the concepts section narrows with
   it. A consumer that truncates instead is not selecting, it is losing the end of the document.

   `describe` takes no `--src` and that is the point: a declared design is what the project
   SAID, and extraction is what the code turned out to be. Skipping it is not an optimisation
   (though it is the difference between 40ms and 8s) — a design document that changed when the
   code changed would not be a declaration. Handing it one is refused rather than ignored: which
   flags a verb can consume is declared in `verb-flags`, and a flag with no reader is a question
   the answer was never going to address.

   That is also where `check` gets its refusal of `--select`. A scoped verdict is the failure the
   three exit codes exist to prevent — a harness handed a green model for a region it never
   checked — and it is not a special case, it is `check` having no reader for the flag.

   Three exit codes, because a consumer must distinguish two failures that look alike from
   the outside:

     0  satisfied — every law holds
     1  UNSATISFIED — laws fired, and the offenders are on stdout
     2  UNDECIDABLE — a law would not compile, the specs would not load, extraction blew up,
        the report would not render. Fukan is fail-closed about this (`law/check` throws
        rather than returning a green list), and so is this: a harness that read 2 as 0 would
        wave through exactly the branch that broke the checker.

   That last case is why the render sits inside `run` and not in `-main`: a throw on the way
   out escapes to the JVM, whose own exit code is 1 — a violation announced by a checker that
   never found one."
  (:require [clojure.edn :as edn]
            [clojure.pprint :as pp]
            [clojure.string :as str]
            [clojure.walk :as walk]
            [fukan.canvas.ingestion.canvas-source :as canvas-source]
            [fukan.canvas.projection.design :as design]
            [fukan.canvas.projection.drawing :as drawing]
            [fukan.canvas.projection.reference :as reference]
            [fukan.canvas.core.lens :as lens]
            [fukan.canvas.core.structure :as s]
            [fukan.canvas.projection.instance :as inst]
            [fukan.cozo.db :as db]
            [fukan.common.extraction.lexicon :as lexicon]
            [fukan.common.extraction.lexicon.decider :as decider]
            [fukan.cozo.law :as law]
            [fukan.cozo.query :as cq]
            [fukan.infra.model :as infra-model]
            [fukan.model.pipeline :as pipeline]
            [fukan.web.explorer :as explorer]))

(def ^:private flag-spelling
  "Every flag, keyword to the argv token — the one place a flag's name is written down, so a
   refusal can name it back to the caller in the form they typed."
  {:src "--src" :spec-dirs "--spec-dirs" :format "--format" :select "--select" :port "--port"
   :nest "--nest" :link "--link" :open "--open" :unplaced "--unplaced" :root "--root"
   :out "--out" :explorer "--explorer" :plane "--plane" :ledger "--ledger" :facts "--facts"
   :changed "--changed" :stats "--stats" :rename "--rename"})

(def ^:private view-parameters
  "The flags of `view` that are a graph request's parameters, under the names the explorer's
   parse reads them by."
  {:nest "nest" :link "link" :select "select" :open "open" :unplaced "unplaced" :root "root"
   :plane "plane"})

(def ^:private verb-flags
  "What each verb can CONSUME. A flag outside its verb's set is refused, because a verb that
   silently ignored one would answer a question nobody asked: `describe --src …` reads as a
   declaration checked against that source root, and it is not — a declaration is what the
   project SAID, and describe never opens the code."
  {"describe" #{:spec-dirs :format :select}
   "check"    #{:src :spec-dirs :format}
   "report"   #{:src :spec-dirs :format :select}
   ;; one answer, as data, so there is no format to choose
   "elements" #{:src :spec-dirs :select}
   ;; the explorer reads the declaration alone, as describe does, and the viewer chooses the rest;
   ;; `--plane` opts in to the producers' planes as well, read from the default source root
   "explore"  #{:spec-dirs :port :plane}
   ;; a graph request's parameters, where to write the image, and whose address to print
   "view"      #{:spec-dirs :nest :link :select :open :unplaced :root :plane :out :explorer}
   "selection" #{:spec-dirs}
   ;; the fabric's reading: `--src` is optional, `--ledger` names the records it reads
   "liveness"  #{:src :spec-dirs :format :ledger :facts :changed}
   ;; the Lexicon readings: the code under `--src` is what speaks the vocabulary, so it is read
   "domain"    #{:src :spec-dirs :format}
   ;; a ledger read through renames: no model, so neither the code nor the declaration
   "retrace"   #{:spec-dirs :ledger :rename}})

(def ^:private model-flags
  "The flags that name the MODEL rather than shape a question about it — given once, before the
   first verb, when several questions are asked of it."
  #{:src :spec-dirs})

(def ^:private alone
  "Verbs asked only on their own: `explore`'s answer is a server that never returns, and `view`'s
   is an address and an image whose `--out` and `--explorer` are a question's flags that would
   otherwise have to be read as the model's."
  #{"explore" "view"})

(def ^:private format-flags
  "Flags the answer a `--format` names cannot consume, whatever its verb takes. The index
   describes the WHOLE design however narrow the question that follows — an index of a selection
   could not tell you what you had not already asked for — so a selection it silently widened
   would be a promise it cannot keep."
  {:index #{:select}})

(def ^:private flag-tokens
  "Every argv token that is a flag."
  (set (vals flag-spelling)))

(def ^:private passed-on-empty
  "The flags that may be given with no value: a graph request's parameters, whose refusal is the
   explorer's parse to make."
  (set (map flag-spelling (keys view-parameters))))

(defn- parse-args
  "The flags GIVEN, as a map — no defaults, so a verb can tell a flag it was handed from one it
   was not. Unknown flags are an ERROR rather than a shrug: a harness that misspells
   `--spec-dirs` would otherwise silently check the default directory and report a clean model it
   never looked at."
  [args]
  (loop [args args, out {}]
    (if-let [[flag value & more] (seq args)]
      ;; a token `flag-spelling` names is a FLAG wherever it stands: in a value's place it means
      ;; the flag before it was given none, and it is read next as the flag it is. A flag with no
      ;; value is refused, never recorded as absent — except a graph request's parameters (and so
      ;; `--select`), recorded as given with none: `view` hands them on for the explorer's parse
      ;; to refuse, and the other verbs' `--select` is read in `with-defaults`
      (let [[value more] (if (contains? flag-tokens value) [nil (rest args)] [value more])]
      (if (and (nil? value) (contains? flag-tokens flag) (not (contains? passed-on-empty flag)))
        (throw (ex-info (str "`" flag "` needs a value") {:flag flag}))
      (case flag
        "--src"       (recur more (assoc out :src value))
        "--spec-dirs" (recur more (assoc out :spec-dirs (vec (.split ^String value ","))))
        "--format"    (recur more (assoc out :format (keyword value)))
        ;; kept as typed: `view` hands it to the explorer's parse, and the other verbs read it
        ;; in `with-defaults`
        "--select"    (recur more (assoc out :select value))
        "--stats"     (recur more (assoc out :stats value))
        ;; repeatable, and comma-separated: every file named is read
        "--ledger"    (recur more (update out :ledger (fnil into []) (.split ^String value ",")))
        ;; repeatable, and comma-separated: `<old id>=<new id>`
        "--rename"    (recur more (update out :rename (fnil into [])
                                          (for [pair (.split ^String value ",")]
                                            (let [[o n] (.split ^String pair "=" 2)]
                                              (if (and (seq o) (seq n))
                                                [o n]
                                                (throw (ex-info (str "`--rename` takes <old id>=<new id>, not "
                                                                     (pr-str pair)) {:flag flag})))))))
        ;; repeatable, and comma-separated: the ids of the elements a change touched
        "--changed"   (recur more (update out :changed (fnil into []) (.split ^String value ",")))
        ;; repeatable: `<plane>=<file>`, every file named put on its plane
        "--facts"     (let [[plane file] (.split ^String value "=" 2)]
                        (when-not (and (seq plane) (seq file))
                          (throw (ex-info (str "`--facts` takes <plane>=<file>, not " (pr-str value)) {:flag flag})))
                        (recur more (update-in out [:facts plane] (fnil conj []) file)))
        ("--nest" "--link" "--open" "--unplaced" "--root" "--plane" "--out" "--explorer")
        (recur more (assoc out (keyword (subs flag 2)) value))
        "--port"      (recur more (assoc out :port (or (parse-long (str value))
                                                       (throw (ex-info (str "`--port` takes a port number, not "
                                                                            (pr-str value))
                                                                       {:flag flag})))))
        (throw (ex-info (str "unknown flag " flag) {:flag flag})))))
      out)))

(defn- unconsumable
  "The message refusing the first flag `verb` cannot consume, or nil when every flag given has a
   reader. Two ways to be unconsumable, and the caller cannot tell them apart from the outside:
   the verb never takes the flag, or the answer its `--format` names has no use for it.

   Presence is what counts, never the VALUE — `--select nil` reads as a request to scope and is
   refused as one. Keying off truthiness let it through to a whole-model verdict, which is the
   belief this refusal exists to prevent."
  [verb opts]
  (let [takes (conj (verb-flags verb) :stats)        ; every verb can say what it cost
        fmt   (:format opts)]
    (or (when-let [k (first (remove takes (keys opts)))]
          (str "`" (flag-spelling k) "` is not a flag `" verb "` takes"))
        (when-let [k (first (filter (get format-flags fmt #{}) (keys opts)))]
          (str "`" (flag-spelling k) "` is not a flag `--format " (name fmt) "` can consume")))))

(def ^:private default-format
  "What a verb answers with when the caller names no `--format`. `report` answers with the counts
   alone, because that is what it is for and because naming offenders is the expensive half — a
   verb whose common use is a number in CI should not resolve every offender to get there."
  {"describe" :edn, "check" :edn, "report" :count, "liveness" :edn, "domain" :edn})

(defn- with-defaults
  "The flags a verb reads, with what it was not given filled in. Defaults live HERE and not in the
   parser because the parser's job is to record what the caller typed: a `--src` seeded before
   anyone asked is indistinguishable from a `--src` the caller passed, and the refusal above
   turns on exactly that difference."
  [verb opts]
  (cond-> (merge {:src (when-not (= "liveness" verb) "src") :spec-dirs ["canvas"] :format (default-format verb) :port 7410
                  :explorer "http://localhost:7410/"}
                 opts)
    ;; `view` passes its selection on unread — the explorer's parse is the one that reads it
    (and (contains? opts :select) (not= "view" verb))
    ;; one that reads as nothing — no value, or `nil` — is refused: it was asked to narrow
    (update :select #(or (edn/read-string %)
                         (throw (ex-info "`--select` needs a selection" {:flag "--select"}))))))

(defn- offender-name
  "Name one offender cell. An eid answers with its entity's name; a `^:value` node has none, so it
   answers with its eid — enough to correlate, and honest that there is no name. A cell that is
   not an eid at all is already its own name and answers with itself.

   That last case is not hypothetical: a law may bind any var as an offender, and the useful one
   is sometimes a VALUE. `every type-reference resolves to a modelled Kind` reports the NAME it
   could not resolve, because the anonymous Schema carrying it has an eid nobody can act on.
   Assuming every cell was an eid turned that finding into a Cozo error."
  [db x]
  (law/offender-label db x))

(defn ^{:malli/schema [:=> [:cat :any :any] :any]}
  findings
  "The violations of the model held in `db`, as data: one entry per law that fired, its
   offenders NAMED rather than left as eids.

   Offenders stay TUPLES. A law whose offender var list is `[?a ?b]` — a band's undeclared
   dependency, say — carries the whole edge in each row, and flattening it to the first var
   would throw away the half that says what to do about it. `:vars` travels with them so a
   consumer can label the columns instead of printing four names and leaving the reader to
   guess which is which; a law that names its offender vars well is legible downstream."
  [db violations]
  {:ok         (empty? violations)
   :violations (vec (for [{:keys [structure law key vars offenders]} violations]
                      (cond-> {:structure structure :law law}
                        key  (assoc :key key)
                        vars (assoc :vars (mapv str vars))
                        ;; sorted by what is PRINTED, not by eid: Cozo returns rows in engine
                        ;; order and an eid does not survive a rebuild, so neither could carry a
                        ;; reader from one run's report to the next
                        true (assoc :offenders (->> offenders
                                                    (mapv #(mapv (partial offender-name db) %))
                                                    (sort-by vec)
                                                    vec)))))})

(defn- row-scope
  "Which of a report's three buckets an offender ROW falls in, given `focus` (nil = the whole
   model). The FIRST cell decides, because that is the offender — the law engine pins a law's
   scope to its first offender var and the worklist readers take that column; the rest of the row
   is the context saying what to do about it.

   `:unadjudicable` is the row whose first cell is not a node at all. A law may bind any var as an
   offender and the useful one is sometimes a VALUE — an unresolvable type-reference reports the
   NAME it could not resolve, because the anonymous Schema carrying it has no eid anyone can act
   on. No node-selection can claim or disclaim such a row, and dropping it would let a scoped
   count read lower than the truth with nothing on stdout saying so."
  [focus row]
  (let [x (first row)]
    (cond (nil? focus)      :in
          (not (int? x))    :unadjudicable
          (contains? focus x) :in
          :else             :out)))

(defn ^{:malli/schema [:=> [:catn [:violations :any] [:focus [:maybe [:vector :Eid]]]] :any]}
  tally
  "`check`'s violations as COUNTS, per law and in total, partitioned against `focus` — a set of
   eids, or nil for the whole model. Three buckets that SUM to the whole: in scope, out of scope,
   and the rows a node-selection cannot adjudicate at all. Totality is the point. A scoped count
   that silently dropped what it could not decide would read green for a region while violations
   sat outside it, which is the failure fukan's three exit codes exist to prevent, one level down.

   Laws are identified by the (structure tag, description) PAIR and ordered by it. `:key` is the
   handle designed for this and it is optional: 8 of the 107 laws that run against fukan's own
   model carry one, so a tally grouped on it would address a fraction of what ran. The key still
   travels for the laws that have it."
  [violations focus]
  (let [rows (fn [v] (frequencies (map (partial row-scope focus) (:offenders v))))
        zero {:in 0 :out 0 :unadjudicable 0}
        laws (->> violations
                  (map (fn [{:keys [structure law key offenders]}]
                         (let [f (merge zero (rows {:offenders offenders}))]
                           (cond-> (assoc f :structure structure :law law
                                            :total (count offenders))
                             key (assoc :key key)))))
                  (sort-by (juxt (comp str :structure) :law))
                  vec)]
    {:counts (reduce (fn [acc l] (merge-with + acc (select-keys l [:in :out :unadjudicable :total])))
                     (assoc zero :total 0)
                     laws)
     :laws   laws}))

(defn- tally-text
  "A tally as the lines that go in a pull request — the totals, then one line per law that fired.
   Every count a reader might quote is on stdout without them re-deriving it from a row list."
  [{:keys [counts laws]} scoped?]
  (str/join "\n"
            (concat [(if scoped?
                       (format "%d in scope, %d outside, %d unadjudicable — %d in the whole model"
                               (:in counts) (:out counts) (:unadjudicable counts) (:total counts))
                       (format "%d %s in the whole model" (:total counts)
                               (if (= 1 (:total counts)) "violation" "violations")))]
                    (for [{:keys [structure law in total]} laws]
                      (format "  %4d/%-4d %s  [%s]" in total law (name structure))))))

(defn- src-roots
  "`--src` as the build takes it: one source root, or — given several, comma-separated, as
   `liveness` and `domain` take them — a vector of them."
  [src]
  (let [ps (str/split (str src) #",")]
    (if (next ps) (vec ps) src)))

(def ^:dynamic ^:private *builds*
  "`[spec-dirs src]` → the model built for it, for an invocation's questions to share. Bound by
   `run` for each invocation, and nil outside one. The operation scope: it lives for one
   invocation, whose inputs do not change while it runs, so nothing in it can go stale."
  nil)

(defn- built
  "The model for `src` under the spec dirs in force: `(build)`, or the one an earlier question of
   the invocation built for the same spec dirs and source root."
  [src build]
  (if-let [b *builds*]
    (let [k [canvas-source/*spec-dirs* src]]
      (or (get @b k)
          (let [db (build)] (vswap! b assoc k db) db)))
    (build)))

(defn- check-verb
  "Build the model under `spec-dirs` from `src` and check it, leaving the render to `render`.

   Naming the offenders is the EDN report's OWN work, so the text format does not do it.
   `--format text` quotes each offender as its authored form and reads nothing `findings`
   computes; running it anyway was a wholly discarded pass — 111 seconds of a 900-namespace
   project's run, naming 4,924 cells that were never printed. The two paths stay honest about
   which one pays."
  [{:keys [src spec-dirs format]}]
  ;; stdout is the REPORT; everything the build narrates (`load-model`'s summary line, an
  ;; extractor's warning) goes to stderr, or a consumer parsing stdout reads prose where it
  ;; expected data.
  (binding [canvas-source/*spec-dirs* spec-dirs, *out* *err*]
    (let [db         (built src #(infra-model/load-model (src-roots src)))
          violations (law/check db)]
      (if (= :text format)
        {:ok (empty? violations) :db db :raw violations}
        (assoc (findings db violations) :db db :raw violations)))))

(defn- report-verb
  "Build the model under `spec-dirs` from `src`, check it, and MEASURE — the same whole-model
   check `check` runs, partitioned against the selection rather than decided by it.

   The check is whole-model and cannot be otherwise: no law takes a focus, so narrowing is
   presentation and never less work. That is what keeps today's scoped number and next month's
   the same measurement — a scope that changed which CozoScript ran would make the two
   incomparable, which is the one property a countdown needs."
  [{:keys [src spec-dirs select]}]
  (binding [canvas-source/*spec-dirs* spec-dirs, *out* *err*]
    (let [db         (built src #(infra-model/load-model (src-roots src)))
          violations (law/check db)
          focus      (when select (lens/focus-nodes db select))
          in-scope   (vec (for [v violations
                                :let [kept (filterv #(= :in (row-scope focus %)) (:offenders v))]
                                :when (seq kept)]
                            (assoc v :offenders kept)))]
      ;; the tally counts every row; only the in-scope ones go on to be named or quoted, which is
      ;; what keeps the naming pass proportional to what is printed rather than to the model
      {:tally    (tally violations focus)
       :scoped?  (some? select)
       :db       db
       :in-scope in-scope})))

(defn- describe-verb
  "Render the project's declared design. No code root: a declaration is what the project SAID,
   and a design document that moved when the code moved would not be one."
  [{:keys [spec-dirs format select]}]
  (binding [canvas-source/*spec-dirs* spec-dirs]
    (let [db (built nil #(pipeline/build-model nil))]
      {:ok true
       :text (if (= :index format)
               ;; the index is a way IN, so it describes the WHOLE design however narrow the
               ;; question that follows — an index of a selection could not tell you what you
               ;; had not already asked for
               (design/design-index db)
               (design/design-text db (if (= :forms format) :forms :prose) select))})))

(defn- sort-of
  "A `:structure/of` cell as the keyword it names — Cozo hands the tag back as a string."
  [t]
  (keyword (str/replace (str t) #"^:" "")))

(defn- source-file
  "The file under `src` (one root, or several comma-separated) that the namespace `ns-name` is read
   from, or nil when no such file exists. Never a path that is not there: a consumer reads this
   file, and a guessed one reads nothing."
  [src ns-name]
  (let [rel (-> ns-name (str/replace "-" "_") (str/replace "." "/"))]
    (first (for [root (str/split (str src) #",")
                 ext  [".clj" ".cljc" ".cljs"]
                 :let [f (str root "/" rel ext)]
                 :when (.isFile (java.io.File. f))]
             f))))

(defn ^{:malli/schema [:=> [:cat :any :map] :any]}
  element-rows
  "Every AUTHORED element in `db` as a row a consumer joins on: `:id`, `:name`, `:sort`, a
   `:declaration` digest, its docstring as `:doc` when it has one, `:refs` naming what its relation
   slots point at, and — where its module pairs with code — `:ns` and `:file`. `opts` carries the
   source root `:src` and an optional `:focus` node-set narrowing the rows.

   `:refs` maps each relation slot to the sorted `:id`s of the declared elements it names, so what
   an element is about can be read without reading its form. A slot holding an anonymous value — a
   signature's type — or an extracted fact names no element and is left out, which makes every ref
   the id of a row this listing has when nothing narrows it.

   The digest is the `:digest/self` the build stored for the element — the SHA-256 of its own
   content (`assemble/node-digest`) — so it moves exactly when what was declared about the element
   moves: a slot value, a member added to a module, a changed signature (a signature is a
   value, counted by its content) — and, for a statement sort's instance, its docstring, which is its
   statement; any other element's docstring is presentation and moves nothing. It does not move
   when only an element it names changes. It is
   what lets a consumer holding its own record about an element tell that element changed without
   reading the model.

   Only an element's MODULE pairs with a namespace; a member takes its module's. An element whose
   module pairs with nothing carries no `:ns` rather than a guessed one, and `:file` is present only
   for a file that exists. Extracted code facts are not elements, and neither is the reflection
   meta-grammar. Rows are ordered by sort, then id, so two runs over one model print the same bytes."
  [db {:keys [src focus]}]
  (let [rules  (s/vocab-rules)
        paired (into {} (cq/q '[:find ?m ?nn :in $ %
                                :where (Module ?m) (design ?m) (corresponds ?m ?ns) (fact ?ns)
                                       [?ns :entity/name ?nn]]
                              db rules))
        owner  (into {} (cq/q '[:find ?e ?m :in $ %
                                :where (Module ?m) (design ?m) (contains ?m ?e)]
                              db rules))
        nodes  (design/declared-nodes db)
        ;; every element read in one batch: one `entity` apiece was three queries an element,
        ;; twenty-seven thousand for nido's design
        ents   (cq/entities db (map first nodes))
        ids    (into {} (map (fn [[e _]] [e (:entity/id (ents e))])) nodes)
        ;; a target outside `ids` is an anonymous value or an extracted fact: it names no element
        ;; ?r is in the find so two relations with one kind and target stay two rows
        refs   (reduce (fn [m [_ from k to]]
                         (if-let [tid (ids to)]
                           (update-in m [from (keyword k)] (fnil conj []) tid)
                           m))
                       {}
                       (cq/q '[:find ?r ?e ?k ?to
                               :where [?r :rel/from ?e] [?r :rel/kind ?k] [?r :rel/to ?to]]
                             db))]
    (->> nodes
         (filter (fn [[e _]] (or (nil? focus) (contains? focus e))))
         (map (fn [[e t]]
                (let [ent  (ents e)
                      ns   (or (paired e) (some-> (owner e) paired))
                      file (when ns (source-file src ns))
                      rs   (refs e)]
                  (cond-> {:id          (:entity/id ent)
                           :name        (:entity/name ent)
                           :sort        (sort-of t)
                           :declaration (:digest/self ent)}
                    (:entity/doc ent) (assoc :doc (:entity/doc ent))
                    (seq rs)          (assoc :refs (into (sorted-map)
                                                         (map (fn [[k v]] [k (vec (sort v))]))
                                                         rs))
                    ns   (assoc :ns ns)
                    file (assoc :file file)))))
         (sort-by (juxt (comp str :sort) (comp str :id)))
         vec)))

(defn- elements-verb
  "Build the model under `spec-dirs` WITH the code under `src`, and list its elements.

   The code is always read. The pairing is the point of the listing, and one that carried
   namespaces only when asked would let a consumer read an absent `:ns` as `pairs with nothing`
   when nothing had looked."
  [{:keys [src spec-dirs select]}]
  ;; A source root that is not there builds the DESIGN alone, which is right for `describe` and
  ;; wrong here: every element would come back unpaired, and an absent `:ns` would read as `pairs
  ;; with nothing` when nothing had looked. Refused as undecidable instead.
  (when-let [gone (first (remove #(.isDirectory (java.io.File. ^String %)) (str/split (str src) #",")))]
    (throw (ex-info (str "no source root at " gone " — elements lists what the code pairs with, "
                         "and there is no code to read")
                    {:src src})))
  (binding [canvas-source/*spec-dirs* spec-dirs, *out* *err*]
    (let [db (built src #(infra-model/load-model (src-roots src)))]
      {:elements (element-rows db {:src src :focus (when select (lens/focus-nodes db select))})})))

(def ^:private readable-side
  "Beyond this many pixels on a side an image is reported with advice to ask for less. Measured
   on fukan's own design: every box opened is 6611x4070, and no label in it survives being shown
   whole."
  2400)

(defn- view-address
  "`explorer`, a base url, carrying `params` as its query: the base's own query parameters are
   kept, except any under a view parameter's name — the view answered is `params` alone, and a
   key the base repeated would be read back over it — and a fragment stays after the query, where
   a url keeps it. Pairs are joined by `&`, so the transport reads `params` back unchanged."
  [explorer params]
  (let [[_ base query fragment] (re-matches #"([^?#]*)(?:\?([^#]*))?(#.*)?" explorer)
        names (set (vals view-parameters))
        kept  (remove (fn [pair]
                        (or (str/blank? pair)
                            (contains? names (java.net.URLDecoder/decode
                                              ^String (first (str/split pair #"=" 2)) "UTF-8"))))
                      (str/split (or query "") #"&"))
        own   (explorer/address params)]
    (str base "?" (str/join "&" (cond-> (vec kept) (seq own) (conj own))) fragment)))

(defn- viewed-model
  "The model `view` and `explore` read: the declared design under `spec-dirs` alone, or — when
   `--plane` was given — that and the planes the composition root's registered producers read
   from `src`. Only whether a plane was asked for is read here: which one, and whether the model
   holds it, is the explorer's to answer."
  [{:keys [spec-dirs src] :as opts}]
  (binding [canvas-source/*spec-dirs* spec-dirs, *out* *err*]
    (pipeline/build-model (when (contains? opts :plane) src))))

(defn- view-verb
  "Build the model `viewed-model` names and answer one view of it by the explorer's own answer,
   handed the verb's flags as a graph request's parameters: `{:address :graph :image}`.

   Nothing here reads a parameter: what `nest` or `open` must look like is the explorer's parse
   to say, so a request it refuses is thrown with its reason. `:image` is present when `out`
   named where to write: the PNG there, the SVG beside it, and the size in pixels."
  [{:keys [out explorer] :as opts}]
  (let [db     (viewed-model opts)
        ;; every flag given is handed on, one given with no value as an empty one: the explorer's
        ;; parse is what refuses it, and dropping it would answer a view nobody asked for
        params (into {} (keep (fn [[flag param]] (when (contains? opts flag) [param (str (get opts flag))])))
                     view-parameters)
        [tag value] (:answer (explorer/answer (constantly db) params))]
    (when-not (= :graph tag)
      (throw (ex-info (str "the view was " (name tag) (when value (str ": " value))) {:answer tag})))
    (cond-> {:address (view-address explorer params)
             :graph   value}
      out (assoc :image
                 (let [picture (drawing/draw value "light")
                       svg     (str (str/replace out #"\.[A-Za-z0-9]+$" "") ".svg")
                       {:keys [width height]} picture]
                   ;; the SVG is named from the PNG's path, so a path already naming an SVG would
                   ;; have its PNG overwritten by it — compared without case, as a case-blind
                   ;; file system (macOS's default) compares them
                   (when (.equalsIgnoreCase ^String svg ^String out)
                     (throw (ex-info (str "`--out` names where the PNG goes and the SVG is written "
                                          "beside it as " svg " — that is the same file; name a "
                                          "path that does not end in .svg")
                                     {:out out})))
                   (with-open [o (java.io.FileOutputStream. (str out))]
                     (.write o ^bytes (drawing/png picture)))
                   (spit svg (drawing/svg picture))
                   (cond-> {:png out :svg svg :width width :height height}
                     (< readable-side (max width height))
                     (assoc :advice (str "too large to read as one image — ask for less with "
                                         "--root, --select, or fewer --open paths"))))))))

(defn- selection-verb
  "The selection reference for the declared design under `spec-dirs`, as text."
  [{:keys [spec-dirs]}]
  (reference/selection-reference
   (binding [canvas-source/*spec-dirs* spec-dirs, *out* *err*]
     (pipeline/build-model nil))))

(defn- explore-verb
  "Build the model `viewed-model` names and serve it on `port`: `{:ok :serving :out}`, where
   `:serving` is the running server and `:out` the line announcing where. The model is built before
   the server starts, so a model that will not build throws here and never opens a port, and nor
   does one that holds no plane named by `--plane`: an explorer that offers no plane would be
   serving something nobody asked for. Which plane a page draws stays the page's request."
  [{:keys [port plane] :as opts}]
  (let [db     (viewed-model opts)
        held   (into #{} (map :name) (:planes (second (:answer (explorer/choices (constantly db))))))
        ;; presence, never the value: `--plane` given with none names no plane the model holds
        _      (when (and (contains? opts :plane) (not (held plane)))
                 (throw (ex-info (str (if (str/blank? plane)
                                        "`--plane` needs a value — name the plane to serve"
                                        (str "the model holds no plane named " (pr-str plane)))
                                      (if (seq held)
                                        (str " — it holds " (str/join ", " (sort held)))
                                        " — no producer read anything from the source root"))
                                 {:plane plane})))
        server (explorer/start port (constantly db))]
    {:ok      true
     :serving server
     :out     (str "fukan explorer: http://localhost:" (explorer/port server) "/\n")}))

(defn- edn-lines
  "`answer` — a map, or a vector — as EDN with one entry of the map (one element of the vector) to
   a line, and one element of each vector value to a line. Not `clojure.pprint`, which spent five
   of the six seconds `elements` took over nido's design laying out its 4,500 rows; this prints
   them in a fraction of one and reads back as the same data (`fukan.fabric.liveness/edn` does the
   same for the same reason)."
  [answer]
  (binding [*print-namespace-maps* false *print-length* nil *print-level* nil]
    (let [entry (fn [[k v]]
                  (if (and (vector? v) (seq v))
                    (str (pr-str k) "\n [" (str/join "\n  " (map pr-str v)) "]")
                    (str (pr-str k) " " (pr-str v))))]
      (if (map? answer)
        (str "{" (str/join "\n " (map entry answer)) "}\n")
        (str "[" (str/join "\n " (map pr-str answer)) "]\n")))))

(defn- printed
  "Call `(f)`, which writes an answer out as text, timed as the run's `:print` phase — a phase of
   its own because laying out an answer has cost more than deciding it (`liveness`'s twelve
   megabytes took thirty seconds in `clojure.pprint`)."
  [f]
  (db/timed :print f))

(defn- liveness-verb
  "The fabric's liveness reading. The tier is resolved when the verb runs, so nothing else this
   namespace does loads it — the kernel and its verbs name nothing of the fabric."
  [{:keys [src spec-dirs format ledger facts changed]}]
  (when (empty? ledger)
    (throw (ex-info "`liveness` needs `--ledger <file>` — the records it reads" {:flag "--ledger"})))
  (binding [*out* *err*]
    (let [build  (requiring-resolve 'fukan.fabric.liveness/build)
          report (requiring-resolve 'fukan.fabric.liveness/report)
          quiet? (requiring-resolve 'fukan.fabric.liveness/quiet?)
          text   (requiring-resolve 'fukan.fabric.liveness/text)
          edn    (requiring-resolve 'fukan.fabric.liveness/edn)
          ;; `--src` may name several paths, comma-separated: code was read when any of them exists
          code?  (boolean (and src (some #(.exists (java.io.File. ^String %)) (str/split src #","))))
          answer (report (build {:spec-dirs spec-dirs :src src :ledger ledger :facts facts})
                         (cond-> {:code? code?} changed (assoc :changed changed)))]
      {:ok  (quiet? answer)
       :out (printed #(if (= :text format)
                        (str (text answer) "\n")
                        (edn answer)))})))

(defn- retrace-verb
  "The records of the ledger `--ledger` names that name an id `--rename` renames, carried to the
   new ids (`fukan.fabric.ledger/carried`): one record to a line, in the ledger's own format, ready
   to append. Copies, not new acts — see `carried`. Reads no model: whether a copy is current is
   the reading's to say, as for any record."
  [{:keys [ledger rename spec-dirs]}]
  (when (empty? ledger)
    (throw (ex-info "`retrace` needs `--ledger <file>` — the records it carries" {:flag "--ledger"})))
  (when (empty? rename)
    (throw (ex-info "`retrace` needs `--rename <old id>=<new id>` — what moved" {:flag "--rename"})))
  (let [read-ledger (requiring-resolve 'fukan.fabric.ledger/read-ledger)
        carried     (requiring-resolve 'fukan.fabric.ledger/carried)
        moved       (binding [*out* *err*]
                      ((requiring-resolve 'fukan.fabric.liveness/moved-digests)
                       {:spec-dirs spec-dirs} (into {} rename)))
        out         (carried (read-ledger ledger) (into {} rename) moved)]
    {:ok true
     :out (binding [*print-namespace-maps* false *print-length* nil *print-level* nil]
            (apply str (map #(str (pr-str %) "\n") out)))}))

(defn- with-stats-to
  "Call `(f)`, and when `file` names one, write what the run cost there as EDN (`db/with-stats`,
   with the verb, the `:total` phase, and the run's `:code`) — whatever the run answered,
   including UNDECIDABLE, because a run that blew its budget is the one whose cost a reader needs.
   A stats file that cannot be written is said on stderr and changes nothing about the answer."
  [file verb f]
  (if-not file
    (f)
    (let [{:keys [value stats]} (db/with-stats #(db/timed :total f))]
      (try (spit file (pr-str (assoc stats :verb verb
                                     :code (cond (:undecidable value) 2 (:ok value) 0 :else 1))))
           (catch Exception e
             (binding [*out* *err*] (println "fukan: could not write --stats to" file "—" (ex-message e)))))
      value)))

(defn- printable
  "`x` with every set made a sorted vector and every map a sorted one, at any depth: the same
   answer prints the same text, in an order a reader can find things in."
  [x]
  (walk/postwalk #(cond (set? %) (vec (sort %))
                        (and (map? %) (not (record? %))) (into (sorted-map) %)
                        :else %)
                 x))

(defn- domain-verb
  "Build the model under `spec-dirs` with the producers' planes over `src` — a root, or several
   paths comma-separated — and answer the Lexicon readings. The readings are the producer's; this
   only gathers them into one answer."
  [{:keys [src spec-dirs]}]
  (let [paths (filterv #(.exists (java.io.File. ^String %)) (str/split (str src) #","))]
    (when (empty? paths)
      (throw (ex-info (str "no source at " src " — the domain is read from the code, and there is "
                           "none to read")
                      {:src src})))
    (binding [canvas-source/*spec-dirs* spec-dirs, *out* *err*]
      (let [db       (pipeline/build-model paths)
            coverage (lexicon/coverage db)]
        (printable
         {:vocabularies  (lexicon/vocabularies db)
          :domain-map    (lexicon/domain-map db)
          :context-map   (lexicon/context-map db)
          :footprint     (lexicon/footprint db)
          :languages     (lexicon/languages db)
          :translators   (vec (sort-by (juxt :ns :fn)
                                       (for [[[n f] vs] (lexicon/translators db)]
                                         {:ns n :fn f :vocabularies vs})))
          :unread-claims (lexicon/unread-claims db)
          :coverage      coverage
          :unspoken      (lexicon/unspoken db coverage)
          :decider       (decider/reading db)})))))

(defn- domain-text
  "The domain answer as a few lines for a person: each vocabulary, how much of it is spoken (and
   how much of that only through an embedding attribute), and the words nothing speaks."
  [{:keys [vocabularies coverage unspoken]}]
  (if (empty? vocabularies)
    "no Lexicon vocabulary is declared under the source read\n"
    (str (str/join "\n"
                   (for [[v {:keys [shapes draws-on]}] (sort-by key vocabularies)
                         :let [{:keys [spoken through total]} (coverage v)]]
                     (str v ": " (count shapes) " shapes, " (or spoken 0) "/" (or total 0)
                          " attributes spoken"
                          (when (pos? (or through 0)) (str " (" through " through embedding)"))
                          (when (seq draws-on) (str ", draws on " (str/join ", " draws-on)))
                          (str/join (for [[w s a] unspoken :when (= w v)]
                                      (str "\n  unspoken  " s "  " a))))))
         "\n")))

(defn- render
  "The verb's answer as the exact text to put on stdout, and whether the model holds:
   `{:ok :out}`. `:out` carries its own trailing newline.

   Under `run`'s `try` for the reason the ns docstring gives. What makes that a live risk rather
   than a theoretical one: naming an offender and quoting its authored form are reads over the
   model db, and they run for the FIRST time exactly when a check first goes red — so a project
   adopting laws meets this path at the moment it most needs the verdict to be true."
  [verb {:keys [format] :as opts}]
  (cond
    (= "describe" verb)
    {:ok true :out (str (:text (describe-verb opts)) "\n")}

    (= "explore" verb)
    (explore-verb opts)

    (= "view" verb)
    (let [v (view-verb opts)] {:ok true :out (printed #(with-out-str (pp/pprint v)))})

    (= "selection" verb)
    {:ok true :out (str (selection-verb opts) "\n")}

    (= "liveness" verb)
    (liveness-verb opts)

    (= "retrace" verb)
    (retrace-verb opts)

    ;; a reading, not a verdict: `:ok` whatever it finds
    (= "domain" verb)
    (let [answer (domain-verb opts)]
      {:ok  true
       :out (if (= :text format)
              (domain-text answer)
              (with-out-str (pp/pprint answer)))})

    ;; a listing is not a verdict, so it is `:ok` whatever the laws say; a model that would not
    ;; build arrives as a throw and is undecidable like any other
    (= "elements" verb)
    (let [v (elements-verb opts)] {:ok true :out (printed #(edn-lines v))})

    ;; a report is not a verdict, so it is `:ok` however many violations it counted. Only a law
    ;; that could not be evaluated stops it, and that arrives as a throw, not as a false bit.
    (= "report" verb)
    (let [{:keys [tally scoped? db in-scope]} (report-verb opts)
          head (tally-text tally scoped?)]
      {:ok  true
       :out (case format
              :count (str head "\n")
              :text  (str head "\n\n" (inst/violations-text db in-scope) "\n")
              (let [v (assoc tally :violations (:violations (findings db in-scope)))]
                (printed #(with-out-str (pp/pprint v)))))})

    :else
    (let [{:keys [ok db raw] :as result} (check-verb opts)]
      {:ok  ok
       :out (if (= :text format)
              (str (inst/violations-text db raw) "\n")
              ;; rendered to a string rather than streamed, so a report that fails half-way
              ;; leaves stdout clean instead of a truncated one under an exit 2
              (printed #(with-out-str (pp/pprint (dissoc result :db :raw)))))})))

(defn- split-questions
  "`args` as `[before questions]`: the tokens before the first verb, and each question as its verb
   followed by its tokens up to the next verb. A token is a verb only where it is not a flag's
   value — after a flag, the next token that is not itself a flag is that flag's value, which is
   how `parse-args` reads it — so `view --root check` names a root and asks no second question."
  [args]
  (loop [[t & more :as args] args, value? false, before [], questions []]
    (cond
      (empty? args)
      [before questions]

      (and (not value?) (contains? verb-flags t))
      (recur more false before (conj questions [t]))

      :else
      (let [value? (contains? flag-tokens t)]
        (if (empty? questions)
          (recur more value? (conj before t) questions)
          (recur more value? before (update questions (dec (count questions)) conj t)))))))

(defn- refused
  "An invocation refused before any question was asked: UNDECIDABLE, with its reason."
  [error]
  {:code 2 :error error :out (with-out-str (pp/pprint {:undecidable true :error error}))})

(defn- ask
  "One question, decided but not yet printed: `{:code :out :error}`, and `:serving` when the verb
   left a server running that `-main` must not exit out from under. `model` is the flags given
   before the verb; the verb reads those it consumes, and its own flags are refused as ever when
   it cannot consume one. A flag given both before and after the verb is refused: which of the
   two was meant is not this namespace's to guess.

   Everything fallible lives here — parsing, the build, the check, and the render — so that
   every way this can fail lands on the same answer, and `-main` is left with a string, a
   stream, and an exit code."
  [verb flags model]
  (let [opts   (try (parse-args flags) (catch Throwable t {:failed t}))
        twice  (when-not (:failed opts) (first (filter (set (keys model)) (keys opts))))
        result (cond
                 (:failed opts)
                 {:undecidable true :error (.getMessage ^Throwable (:failed opts))}

                 twice
                 {:undecidable true :error (str "`" (flag-spelling twice) "` is given both before and after `" verb "`")}

                 :else
                 (if-let [refusal (unconsumable verb opts)]
                   {:undecidable true :error refusal}
                   (with-stats-to (or (:stats opts) (:stats model)) verb
                     #(try (render verb (with-defaults verb (merge (select-keys model (verb-flags verb)) opts)))
                           (catch Throwable t
                             {:undecidable true
                              :error       (.getMessage t)
                              :because     (mapv :law (:unsupported (ex-data t)))})))))]
    (if (:undecidable result)
      {:code 2 :error (:error result) :out (with-out-str (pp/pprint result))}
      (cond-> {:code (if (:ok result) 0 1) :out (:out result)}
        (:serving result) (assoc :serving (:serving result))))))

(defn- several
  "Every question, in order, as `[{:asked :code :out :error}]` printed one to a line, and the worst
   of their exit codes — after refusing an invocation that is not one model: a model flag, or
   `--stats`, after a verb (they belong before the first), or a verb asked only alone."
  [questions model]
  (let [after (some (fn [[verb & flags]]
                      (when-let [k (first (filter (conj model-flags :stats)
                                                  (keys (try (parse-args flags) (catch Throwable _ {})))))]
                        (str "`" (flag-spelling k) "` is given after `" verb "`: when several questions are "
                             "asked it names the whole invocation, so it comes once, before the first verb")))
                    questions)
        lone  (some (comp alone first) questions)]
    (cond
      after (refused after)
      lone  (refused (str "`" lone "` is asked alone, not beside other questions"))
      :else
      (let [{:keys [out worst]}
            (with-stats-to (:stats model) (str/join " " (map first questions))
              (fn []
                (let [answers (mapv (fn [[verb & flags :as q]]
                                      (let [{:keys [code out error]} (ask verb flags (dissoc model :stats))]
                                        (cond-> {:asked (vec q) :code code :out out}
                                          error (assoc :error error))))
                                    questions)
                      worst   (apply max (map :code answers))]
                  {:ok (zero? worst) :undecidable (= 2 worst) :worst worst
                   :out (printed #(edn-lines answers))})))]
        {:code worst :out out}))))

(defn- run
  "One invocation: the model flags given before the first verb, then one question or several,
   every model they build built once. `{:code :out :error}`, as `ask` answers."
  [args]
  (let [[before questions] (split-questions args)
        model (try (parse-args before) (catch Throwable t {:failed t}))
        stray (first (remove model-flags (keys (dissoc model :failed :stats))))]
    (binding [*builds* (volatile! {})]
      (cond
        (or (empty? questions) (and (seq before) (not (contains? flag-tokens (first before)))))
        (refused (str "unknown verb " (pr-str (if (seq before) (first before) (first args))) " — expected "
                      (str/join " or " (map #(str "`" % "`") (sort (keys verb-flags))))))

        (:failed model)
        (refused (.getMessage ^Throwable (:failed model)))

        stray
        (refused (str "`" (flag-spelling stray) "` shapes a question, not the model: give it after the verb it is for"))

        (= 1 (count questions))
        (let [[verb & flags] (first questions)] (ask verb flags model))

        :else
        (several questions model)))))

(defn ^{:malli/schema [:=> [:cat [:sequential :string]] :nil]}
  -main
  [& args]
  (let [{:keys [code out error serving]} (run args)]
    ;; the sentence goes to stderr and the report to stdout: a consumer parsing stdout must find
    ;; data there whatever happened, and a human wants the reason without reading edn for it
    (when error (binding [*out* *err*] (println "fukan UNDECIDABLE:" error)))
    (print out)
    ;; `print` does not flush the way `println` does, and `System/exit` skips the flush
    ;; `clojure.main` performs on the way out — an unflushed report is a verdict with no
    ;; evidence under it
    (flush)
    ;; a serving verb's answer is the server itself: exiting would take it down
    (if serving
      @(promise)
      (System/exit code))))
