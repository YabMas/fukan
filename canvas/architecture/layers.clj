(ns canvas.architecture.layers
  "The stack's three layers, declared over fukan's code: declaring, evaluating, reasoning
   (`doc/STACK.md` §2). The Subsystems beside this file say which capability a kernel module serves;
   this says which layer every namespace of the repository is in, and what each may reach.

   A `Region` each, `Band`'s successor: a namespace is in exactly one, the one with the longest
   prefix naming it, which a `Band` does not give. The layer laws are what is left out of each
   `:may-depend`. They hold what one namespace requires, calls or supplies of another; a sort a query
   names by its keyword is no such edge, so a layer that knows another's words that way is not seen
   here.

   Three regions stand outside the layers, because each declares and evaluates in one namespace:
   `ClaimStatement`, `TypeDialect` and `Areas`. Each says what holds it back. A layer that
   reaches one of them reaches an evaluator through it; every other edge the layers have is theirs."
  (:require [fukan.common.vocab.code.region :refer [Region]]))

;; ── declaring ────────────────────────────────────────────────────────────────

(Region Language
  "The declaring language, and the words every vocabulary is written with: the substrate, attributes,
   Lexicon, in whose shapes and queries `defstructure` and `defrelation` declare, their rules and laws,
   the plug-point a type dialect fills, reflection, the discovery of instance specs, the containment
   genus, what a container shows and hides, roles, levels and the mention of a produced node. It reaches nothing: no engine, no code, no
   package."
  {:prefix ["fukan.canvas.core" "fukan.canvas.ingestion"
            "fukan.common.vocab.grouping" "fukan.common.vocab.role" "fukan.common.vocab.interior"
            "fukan.fabric.level" "fukan.fabric.produced"
            "lexicon"]})

(declare ClaimStatement TypeDialect)

(Region SelectingStatements
  "The fabric's statements made of whatever a selection chooses: the generic, and the player a role's
   description found. Each selecting slot's sort names the pass that evaluates it and requires none."
  {:prefix     ["fukan.fabric.generic" "fukan.fabric.role"]
   :may-depend [Language]})

(Region Statements
  "The fabric's statements that rest on a claim: the realization link, the justification, the decision."
  {:prefix     ["fukan.fabric.realizes" "fukan.fabric.justification" "fukan.fabric.decision"]
   :may-depend [Language ClaimStatement]})

(Region SoftwareVocabulary
  "The software package's words: Module, Operation, Kind, Effect and the rest, its patterns, and the
   library a project defines its resources with."
  {:prefix     ["fukan.common.vocab" "fukan.resource" "fukan.system"]
   :may-depend [Language TypeDialect]})

(Region Declaring
  "The declaring layer: it states, and holds no truth value."
  {:child [Language SelectingStatements Statements SoftwareVocabulary]})

;; ── evaluating ───────────────────────────────────────────────────────────────

(Region Conditions
  "Conditions evaluated over a model already built: the graph store and its queries, the laws, the
   selections, the record of the evaluations made, and verdict, which evaluates a declared domain in
   memory."
  {:prefix     ["fukan.cozo" "fukan.canvas.core.lens" "fukan.fabric.selection" "fukan.fabric.ledger"
                "verdict"]
   :may-depend [Language]})

(Region Observing
  "Reading the world into the model: the plug-points extractors and producers fill, the build that
   runs them, and facts read from a file."
  {:prefix     ["fukan.model" "fukan.fabric.facts"]
   :may-depend [Language Conditions]})

(Region SoftwareExtraction
  "The software package's evaluators: code, resources and Lexicon domains read from source, their
   correspondence with the design, and readings of the package's relations."
  {:prefix     ["fukan.common.extraction" "fukan.common.readings"]
   :may-depend [Language Conditions SoftwareVocabulary TypeDialect]})

(Region Passes
  "What evaluates a statement by adding to the model: the players a role's description finds and the
   claims a generic's selection makes. The statement names its pass and requires none of this."
  {:prefix     ["fukan.fabric.players" "fukan.fabric.instantiation"]
   :may-depend [SelectingStatements ClaimStatement Conditions Observing]})

(Region Evaluating
  "The evaluating layer: one statement against the world. It combines no statements, so nothing here
   reaches the reasoning."
  {:child [Conditions Observing SoftwareExtraction Passes]})

;; ── reasoning ────────────────────────────────────────────────────────────────

(Region Reasoning
  "The reasoning layer: what follows from the statements and their evaluations — the liveness
   calculus and its reading. It is handed a model and queries it. It reaches neither what reads the
   world nor any package."
  {:prefix     ["fukan.fabric.calculus" "fukan.fabric.liveness"]
   :may-depend [Language SelectingStatements Statements ClaimStatement Conditions]})

;; ── in no one layer ──────────────────────────────────────────────────────────

(Region ClaimStatement
  "The claim, which also carries the engine's spelling of a predicate its law uses."
  {:prefix     ["fukan.fabric.claim"]
   :may-depend [Language SelectingStatements Conditions]})

(Region TypeDialect
  "The malli dialect: the vocabulary a type is written in, which declares, beside checking a value
   against a type and rendering a stored type back, which evaluate. Loading the vocabulary is what
   registers all of it."
  {:prefix     ["fukan.common.typing" "fukan.common.generated-names"]
   :may-depend [Language Conditions]})

(Region Areas
  "The groupings claimed by namespace prefix. They declare, beside the engine's spelling of the two
   predicates and the one computed rule their membership needs, which is an evaluator's."
  {:prefix     ["fukan.common.vocab.code.region" "fukan.common.vocab.code.band"
                "fukan.common.vocab.code.part"]
   :may-depend [Language SoftwareVocabulary Conditions]})

;; ── above the layers ─────────────────────────────────────────────────────────

(Region Surface
  "What uses the layers and is used by none of them: the renderings, the explorer, the command line
   and the REPL, and the namespaces that put a tier or a model together. `fukan.common` and
   `fukan.fabric` name the two that load a whole tier; what lies below them belongs to a layer
   (`fukan.layers-test`)."
  {:prefix     ["fukan.canvas.projection" "fukan.web" "fukan.cli" "fukan.repl" "fukan.core"
                "fukan.infra" "fukan.common" "fukan.fabric" "fukan.fabric.model"]
   :may-depend [Language SelectingStatements Statements SoftwareVocabulary Conditions Observing SoftwareExtraction
                Reasoning ClaimStatement TypeDialect Areas Passes]})
