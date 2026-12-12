(ns canvas.claims.domain-readings
  "What reading how much of a vocabulary the code speaks commits fukan to: the reverse of the
   signature law, as a reading, computed without a negation over speaking, and answered to a
   program by one verb. Each Claim's name is the id the design record carries for it and its
   docstring is the record's statement."
  (:require [canvas.vocab.claim :refer [Claim]]
            [canvas.architecture.ingestion.extraction :as extraction]
            [canvas.architecture.orchestration.cli :as cli]))

(Claim unspoken-is-a-reading
  "How much of a vocabulary is spoken is a reading, not a law. lx/coverage answers, per
   vocabulary and per shape, every attribute with its kind, the things whose signature takes or
   gives it, the views selecting it, the namespaces holding a function that speaks it, and
   whether anything does; lx/unspoken is the set of [vocabulary shape attribute] it marks
   unspoken. No law fires on an unspoken word: a vocabulary may declare a word before any code
   says it."
  {:about [extraction/extraction] :evidence "round"})

(Claim spoken-is-read-positively
  "Coverage gathers what is spoken by positive queries alone — takes-attribute, gives-attribute,
   selects — and takes what is unspoken as a set difference in Clojure. No query it runs puts
   speaks-of, takes-attribute or gives-attribute under a not or not-join."
  {:about [extraction/extraction] :evidence "round"})

(Claim spoken-means-named-or-embedded
  "An attribute is spoken where it is named — by a signature, directly or through a view it names,
   or by a view's selection — or through embedding: every attribute of a value shape a spoken
   attribute embeds is spoken, transitively, followed over the producer's :embeds facts with no
   negation. A row spoken through embedding carries :through, the embedding attributes, and keeps
   its direct counts; unspoken excludes it. In the reference, customer/address is spoken directly
   and address/city through it."
  {:about [extraction/extraction] :evidence "round"})

(Claim reference-coverage-by-hand
  "fukan.reference-shop-test states, worked out by hand from the declarations, that 14 of the
   shop's 21 attributes are spoken, 2 of them through embedding, and 4 of the web's 6, and names
   the 9 that are not."
  {:about [extraction/extraction] :evidence "round"})

(Claim domain-verb-answers-readings
  "fukan.cli's domain verb builds the model with the producers' planes over --src (a root, or
   several paths comma-separated) and answers, as EDN with every set a sorted vector and every map
   sorted, the vocabularies, domain-map, context-map, footprint, languages, translators,
   unread-claims, coverage and unspoken; --format text is a person's summary of the same answer.
   It never judges: it exits 0 whatever it finds."
  {:about [cli/cli] :evidence "round"})

(Claim no-domain-answers-empty
  "A source declaring no Lexicon vocabulary answers the same keys, empty, with exit 0. A --src
   naming no path that exists is undecidable, exit 2: an empty answer would read as declaring no
   domain when nothing had looked."
  {:about [cli/cli] :evidence "round"})

(Claim several-source-paths-build
  "pipeline/build-model takes one source root or a vector of paths; the paths that exist are
   handed to the extractor together, and none existing builds the design alone. Its signature and
   extract-facts', in the code, the canvas Operations and the FactExtractor plug-point's shape,
   say [:or Path [:vector Path]], so the design and the code agree."
  {:about [cli/cli] :evidence "round"})

(Claim readings-documented
  "CLAUDE.md's Lexicon section names coverage, unspoken and the domain verb, and its Key Files
   entry for fukan.cli lists the verb."
  {:about [extraction/extraction cli/cli] :evidence "round"})
