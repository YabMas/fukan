(ns fukan.canvas.core.rules
  "The fixed substrate rules — vocab-agnostic datalog the model always carries, independent of any
   vocabulary. The vocab-DERIVED rules (kind / relation / relation-inclusion / defrelation /
   compiler-minted closures / the essential correspond's `corresponds`/`realized-*` pairing rules)
   are emitted by the kernel's closed declaration lowering
   (`fukan.canvas.core.structure/terms-of`) from what the VOCABULARY declares — containment
   (`contains`, its closure, `within`) is no exception, and rides ordinary relation elements like
   any other. This namespace holds only the fixed substrate, which `terms-of` composes in. It takes
   no dependency on the kernel, so the kernel can consume the rules (in `check`) without a
   `structure ↔ rules` cycle.")

(def substrate-rules
  "Fixed rules for substrate relations — vocab-agnostic: `named` (over `:entity/name`) and the
   two PROVENANCE strata over the stratum attribute (`substrate/stratum-attr` = `:val/extracted`,
   embedded literally here because these rules are pure quoted data — keep in sync): `(fact ?n)`
   a node stamped by the build as extracted-from-code, `(design ?n)` an authored node (the
   positive `:structure/of` clause keeps the rule range-bound under negation). `(plane ?n ?p)`
   reads the label a produced node arrived under (`substrate/plane-attr` = `:val/plane`, embedded
   literally for the same reason) — a name the composition chose; the kernel knows none.
   `(identity ?n ?id)` reads a node's stable `:entity/id` and `(digest ?n ?d)` the `:digest/self`
   the build stored for it — the SHA-256 of its own content (`assemble/node-digest`), which for an
   extracted function or namespace covers its `:digest/source` too, so one stored value answers
   whether a node moved. `(digest-with-doc ?n ?d)` reads the digest WITH its docstring, which the
   build stores only for a node whose own digest leaves a docstring out
   (`assemble/node-digest`) — what a record traced before docstrings left digests names.
   `(digest-before ?n ?d)` reads the digest a node had before its producer's source digest took in
   more, stored only for a node it did so for.

   Every rule here is ONE body over stored attributes, so the query compiler inlines each at its
   call site rather than emitting a rule (a rule is a view, and a view has no key).

   `contains` and `within` are NOT here and no longer anywhere in the kernel: they are declared by
   the VOCABULARY as relation elements (`fukan.common.vocab.grouping` / `…vocab.code.module`). Until
   2026-07-17 the kernel emitted both — this docstring claimed the substrate named no code-vocab
   relation, which was true only because the hardcoding sat one file over, in `structure/terms-of`."
  '[[(named ?e ?n) [?e :entity/name ?n]]
    [(fact ?n) [?n :val/extracted true]]
    [(plane ?n ?p) [?n :val/plane ?p]]
    [(identity ?n ?id) [?n :entity/id ?id]]
    [(digest ?n ?d) [?n :digest/self ?d]]
    [(digest-with-doc ?n ?d) [?n :digest/with-doc ?d]]
    [(digest-before ?n ?d) [?n :digest/before ?d]]
    [(design ?n) [?n :structure/of ?_k] (not [?n :val/extracted true])]])
