(ns fukan.fabric
  "The fabric tier — one require that registers it: levels, claims, links and justifications, the
   ledger's fact sorts and its producer, and the liveness calculus over them (fabric model v0.7,
   phase 2). Loaded by require, never discovered. It depends on the kernel and on nothing of
   `fukan.common` beyond the `contains` genus its rules read by name; the kernel names nothing of
   it."
  (:require [fukan.fabric.level]
            [fukan.fabric.produced]
            [fukan.fabric.generic]
            [fukan.fabric.claim]
            [fukan.fabric.realizes]
            [fukan.fabric.justification]
            [fukan.fabric.ledger]
            [fukan.fabric.facts]
            [fukan.fabric.calculus]))
