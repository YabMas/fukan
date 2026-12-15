(ns fukan.common
  "The fukan common modelling grammar — one require that registers the whole vocabulary.
   Requiring this ns loads every element of the code grammar plus the malli type dialect,
   the Clojure extraction seam and the Lexicon producer beside it (a domain's behaviour included), so the full grammar is registered
   (e.g. for the print-dual) without depending on spec discovery. A consuming project
   `(:require [fukan.common])` for the complete grammar, or requires the specific
   `fukan.common.vocab.*` elements it authors against. (Grammar REFLECTION is NOT here — it is
   kernel-native machinery in `fukan.canvas.core.reflect`, core, not the reusable vocab.)"
  (:require [fukan.common.vocab.grouping]
            [fukan.common.vocab.role]
            [fukan.common.vocab.code.kind]
            [fukan.common.vocab.code.effect]
            [fukan.common.vocab.code.operation]
            [fukan.common.vocab.code.module]
            [fukan.common.vocab.code.subsystem]
            [fukan.common.vocab.code.region]
            [fukan.common.vocab.code.band]
            [fukan.common.vocab.code.stratum]
            [fukan.common.vocab.patterns.plug-point]
            [fukan.common.vocab.patterns.fulfilment]
            [fukan.common.typing.malli]
            [fukan.common.extraction.core]
            [fukan.common.extraction.lexicon]
            [fukan.common.extraction.lexicon.domain]))
