(ns canvas.claims.signature-comparison
  "What the design of the multi-arity signature comparison commits to. The comparison lives in the
   malli dialect, which is no declared element of this self-model (canvas/architecture models src/
   only), so the claims are about cozo-law, the module whose evaluation they govern. Each Claim's
   name is the id the design record carries for it and its docstring is the record's statement."
  (:require [canvas.vocab.claim :refer [Claim]]
            [canvas.architecture.cozo.law :as law]))

(Claim comparison-meaning-unchanged
  "arrow-differs, arrow-agrees and signature-differs hold of exactly the pairs they held of before the rewrite, so :correspondence/signature-disagrees reports the same offenders on every model."
  {:about [law/cozo-law] :evidence "round"})
