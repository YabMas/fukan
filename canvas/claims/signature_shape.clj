(ns canvas.claims.signature-shape
  "What deciding signature agreement by SHAPE IDENTITY commits fukan to: every arrow carries one
   name-free shape, two arrows agree exactly when they share it, so nothing the agreement law
   reaches under a negation relates two arities pairwise, and the law costs what its pairs cost.
   The comparison lives in the malli dialect, which is no declared element of this self-model
   (canvas/architecture models src/ only), so claims about it sit on the typing plug-point module.
   Each Claim name is the id the design record carries for it and its docstring is the
   record statement."
  (:require [canvas.vocab.claim :refer [Claim]]
            [canvas.architecture.kernel.typing :as typing]
            [canvas.architecture.ingestion.extraction :as extraction]
            [canvas.architecture.cozo.law :as law]))

(Claim shape-stored-for-every-arrow
  "Every arrow schema in the model, authored or extracted and in either spelling (`:=>` or `:->`), carries exactly one shape, and its parameter types by position, its result, and its guard when one is written are stored on that shape and not on the arrow. A shape is a content-deduplicated value holding those and nothing else. The arrow keeps what the shape does not hold: its spelling, its parameter names and its properties. Two arrows have the same shape exactly when they have the same parameter type at every position, the same result and the same guard. A shape is built by the dialect's reader alone and is never authored. Rendering a schema, and the dialect relations that read an arrow's parameters, result or guard (arrow-param-at, signature-type, signature-in, signature-out, schema-part), answer as they did before the change."
  {:about [typing/typing] :evidence "round"})

(Claim arrow-agreement-is-shape-identity
  "Two arrows, whether two single-arity signatures or two arities of multi-arity ones, agree exactly when they share one shape. arrow-differs holds exactly when they do not, and arrow-agrees exactly when they do. signature-differs decides whether an arity of one multi-arity schema has a partner in the other by whether one of the other's arities carries its shape. There is one definition of arrow agreement, and the separate arity comparison (arity-pair, arity-differs, arity-agrees) does not exist."
  {:about [typing/typing] :evidence "round"})

(Claim comparison-owned-by-dialect
  "Whether two signatures say the same thing is defined once, by the type dialect. signature-differs says an arrow against a multi-arity function never agrees. Two arrows agree by shape. Two multi-arity functions agree when every arity of each has an arity of the other with its shape. The correspondence law calls signature-differs and restates none of it."
  {:about [typing/typing] :evidence "round"})

(Claim comparison-is-total
  "signature-differs, arrow-differs and arrow-agrees are defined over every pair of schemas of the right shape in the model, not only over pairs some caller compares. Any query may ask them of any two schemas, and the coverage test does."
  {:about [typing/typing] :evidence "round"})

(Claim dialect-ignorant-of-correspondence
  "The dependency between the dialect and the correspondence runs one way. The Clojure tier's operation namespace requires the dialect. No rule, require or relation head in the dialect names corresponds, Operation, Fn, or any other relation or sort of the extraction tier. No relation reached from signature-differs takes contributions from a higher tier."
  {:about [typing/typing extraction/extraction] :evidence "round"})

(Claim no-pairwise-relation-under-negation
  "No rule reached from signature-differs through a not or not-join relates two schemas pairwise. What its multi-arity bodies negate relates one function schema to the shapes of its arities. So whatever the engine computes whole under those negations is linear in the model's child edges and arrows, never quadratic in arities."
  {:about [typing/typing law/cozo-law] :evidence "round"})

(Claim signature-verdicts-unchanged
  "Over any model, :correspondence/signature-disagrees names the same offenders it named at d59c0bcd. A test holds this on a model with real disagreements. A differing parameter, a reordering, an arity-count difference, a differing result, a differing guard, a design signature against an unsigned function, one arity against several, and two multi-arity signatures where one arity of one has no agreeing arity in the other each fire, and agreeing pairs (including arities written in another order and parameters named on one side only) do not. The same test passes against d59c0bcd."
  {:about [extraction/extraction typing/typing] :evidence "round"})

(Claim signature-law-cost-follows-its-pairs
  "Every rule in the signature-agreement law's program that relates two schemas or two arities ranging independently over the model is reached only positively, after the law has bound its pairs through corresponds, so the law never compares every pair of signatures. A scale test over a synthetic model with no Operations and several hundred arities holds the law to at most 5 s."
  {:about [law/cozo-law typing/typing] :evidence "round"})

(Claim change-lands-green-by-squashed-pr
  "The change lands on fukan main as one squashed PR. At its landing commit fukan's test suite (`clojure -M:test`) passes, and the PR quotes the signature-agreement law's time on brian's model before and after the change."
  {:about [typing/typing extraction/extraction law/cozo-law] :evidence "round"})
