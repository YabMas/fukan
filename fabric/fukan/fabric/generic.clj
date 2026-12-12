(ns fukan.fabric.generic
  "Fabric — `Generic`: one claim stated once for every element in a role — `Claim<T>`. Its TEXT is
   its docstring, as a claim's is; `:select` chooses the elements it is stated of, a datalog
   selection binding `?n` over the design, read the way a law's `:where` is. What holds of each
   chosen element is an INSTANCE: an ordinary `Claim` with `:instance-of` the generic, owned by the
   element it is about and reading that element alone (`fukan.fabric.claim`).

   A generic is not itself a claim. It is never live, due or moot: nothing is asked of it but its
   form, which every instance shares (`fukan.fabric.calculus`). Its instances are wanted while the
   element HOLDING it (`:owner`, the generic's holder) is wanted, whatever else wants their own
   elements.

   - `:owner` — the element that holds the generic: whose design act stated it, and every
     instance's why. Not the instances' owner.
   - `:kind`, `:source` — what each instance is: a guarantee or an assumption, judged or computed.
   - `:select` — the selection, binding `?n`. It quantifies over the design: a role an element
     plays, a quality a rule derives, a sort — never one of them to the exclusion of the others,
     since an element may be chosen by any number of generics and by one through several roles."
  (:require [fukan.canvas.core.structure :refer [defstructure defrelation]]
            [fukan.fabric.level]
            [fukan.fabric.produced]))

(defstructure Generic
  "One statement for every element its selection chooses: the docstring is the statement,
   `:owner` the element holding it, `:kind` and `:source` what its instances are, `:select` the
   selection binding `?n`."
  {:owner  Any
   :kind   [:enum "guarantee" "assumption"]
   :source [:enum "computed" "judged"]
   :select [:? {:form true} :any]}

  (law "a generic chooses its elements by a selection"
    {:key :fabric/generic-unselected
     :offenders [?g]
     :where [(is ?g ::Generic) (not-join [?g] [?g :val/select ?s])]})

  (law "a generic's holder is at some level — an element in no level holds no generic"
    {:key :fabric/generic-holder-in-no-level
     :offenders [?g ?p]
     :where [(fabric-generic-holder ?g ?p) (not-join [?p] (fabric-level-of ?p ?l))]}))

(defrelation :fabric-generic-holder
  "The element `?p` holding the generic `?g`."
  [?g ?p]
  [(is ?g ::Generic) (owner ?g ?x) (fabric-resolves ?x ?p)])
