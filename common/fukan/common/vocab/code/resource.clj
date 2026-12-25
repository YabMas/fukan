(ns fukan.common.vocab.code.resource
  "Code vocab — `Resource`: what a running system makes once and hands to the code that needs it, and of
   which a second system in the same process would have its own: a connection pool, an object store, the
   client of an outside service, a cache.

   A project defines one in its source, with the library `fukan.resource`, and a design refers to the var
   of that definition. So the name an area lists under `:resources`, the name a signature takes, and what
   the running code starts are one definition (`fukan.common.extraction.resource` reads it).

   A function has a resource when its signature takes it. Some resources lend something for the length of
   a call, as a database lends a connection (the loan pattern). Nothing declares that: it is read off the
   functions of the area that starts the resource. One that takes the resource and a function to call says,
   in that function's own signature, what it will hand it. A signature so shows which of three things a
   function is:

     an operation  takes the resource, and says what one unit of work is
     a step        takes the loan, and works inside a unit somebody else opened
     anything else takes neither, and so works on values alone

   The laws are in `fukan.common.vocab.code.part`."
  (:require [clojure.string :as str]
            [fukan.canvas.core.structure :refer [defstructure]]
            [fukan.common.typing.malli :refer [Nameable]]))

(defn read-fn-name
  "`\"app.db/open\"` → the clauses of the `FnName` it is."
  [qualified]
  (let [[in own] (str/split (str qualified) #"/" 2)]
    [(list 'in in) (list 'own own)]))

(defstructure ^:value FnName
  "The qualified name of a function, as a declaration writes it, whether or not the code has one of it."
  {:in :string                          ; the namespace
   :own :string}                        ; the name in it
  (reader read-fn-name))

(defstructure Resource
  "One resource, by the name signatures give it, with the functions that start and stop it. One with no
   `:start` is given to the system from outside, as its configuration is."
  {:start [:? FnName]
   :stop [:? FnName]}
  (sub Nameable))
