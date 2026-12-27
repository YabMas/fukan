(ns fukan.fabric
  "The fabric tier — one require that registers it: levels, claims and their statement types,
   links, justifications and decisions, the ledger's fact sorts and its producer, and the liveness
   calculus over them (fabric model v0.7, phase 2). Loaded by require, never discovered. It depends on the kernel and on nothing of
   `fukan.common` beyond three structural primitives: the `contains` genus its rules read by name,
   what a container shows and hides (`interior`), and `Role`, which a generic's selection reads. A design held as facts — a project with no canvas
   — is read with the fabric loaded and nothing else, and a facts file may name only a sort a loaded
   vocabulary declares, so the fabric loads `Role` for it. The kernel names nothing of the fabric."
  (:require [fukan.common.vocab.grouping]
            [fukan.common.vocab.interior]
            [fukan.common.vocab.role]
            [fukan.fabric.level]
            [fukan.fabric.produced]
            [fukan.fabric.generic]
            [fukan.fabric.role]
            [fukan.fabric.claim]
            [fukan.fabric.realizes]
            [fukan.fabric.justification]
            [fukan.fabric.ledger]
            [fukan.fabric.facts]
            [fukan.fabric.calculus]
            [fukan.fabric.decision]))
