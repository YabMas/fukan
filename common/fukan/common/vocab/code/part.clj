(ns fukan.common.vocab.code.part
  "What a region is made of, as elements a law can read. A Region says where code sits and what may
   reach it; these say what KIND of thing sits there, and each kind owes something of its own.

     Subdomain  an area of what the business does, at a depth (Evans's subdomain, Lakos's levels)
     Mechanism  machinery the subdomains are built from (Evans's cohesive mechanism)
     Adapter    connects the system to one kind of outside: what starts work, or what work reaches (Cockburn)

   A part sits in a region and claims its namespaces by prefix, as a Region does. Where two parts
   claim one namespace the longer claim decides.

   A part, like a region, is an `Area`, and says which `:resources` its code may have. That is closed: besides those, its
   code has only the ones it starts itself.

   A namespace in no part is unread, not wrong. A part's law needs both ends placed, so its count
   rises as more packages are."
  (:require [fukan.canvas.core.structure :refer [defrelation defstructure]]
            [fukan.common.vocab.code.region :as region :refer [Area Region]]
            [fukan.common.vocab.code.resource]
            [fukan.common.vocab.grouping :as grouping]))

(defstructure Subdomain
  "One area of what the business does, placed at a depth. It may depend on the subdomains of a lesser
   depth and on no others, so one number states what a list of allowed neighbours would, and two at
   one depth do not reach each other."
  {:sits-in [:? Region]
   :depth [:? :int]}
  (sub Area)

  (law "a subdomain depends only on subdomains of a lesser depth"
    {:scope :global
     :key :subdomain/reaches-up
     :offenders [?from ?to ?a ?b]
     :where [(ns-depends ?from ?to) (in-part ?from ?a) (in-part ?to ?b)
             [(not= ?a ?b)] (is ?a ::Subdomain) (is ?b ::Subdomain)
             [?a :val/depth ?da] [?b :val/depth ?db] [(<= ?da ?db)]]})

  (law "every subdomain has a depth"
    ;; Without one the law above has nothing to compare and passes it in silence.
    {:key :subdomain/no-depth
     :offenders [?s]
     :where [(is ?s ::Subdomain) (not-join [?s] [?s :val/depth ?d])]})

  (law "an element is held by one thing"
    ;; Its home is beneath what holds it, so two holders would be two homes. Ranges over regions and
    ;; groupings too.
    {:scope :global
     :key :part/two-holders
     :offenders [?e ?a ?b]
     :where [(held-by ?e ?a) (held-by ?e ?b) [(not= ?a ?b)]]})

  (law "a part's namespaces are in no region but the one it sits in"
    ;; Ranges over every part, and is stated here because a law needs one home.
    {:scope :global
     :key :part/outside-its-region
     :offenders [?ns ?r ?other]
     :where [(in-part ?ns ?r) (sits-in ?r ?home) (in-region ?ns ?other) [(not= ?home ?other)]]}))

(defstructure Mechanism
  "Machinery the rest of its region is built from. It says how and never what, so it names no
   subdomain. `:reached-by` closes it: where it names regions, their code reaches it and no other does,
   whatever the regions' own edges allow, and it reaches none of them back."
  {:sits-in [:? Region]
   :reached-by [:* Region]}
  (sub Area)

  (law "a mechanism depends on no subdomain"
    {:scope :global
     :key :mechanism/names-a-subdomain
     :offenders [?from ?to ?a ?b]
     :where [(ns-depends ?from ?to) (in-part ?from ?a) (in-part ?to ?b)
             (is ?a ::Mechanism) (is ?b ::Subdomain)]})

  (law "a mechanism that says who reaches it does not reach them back"
    {:scope :global
     :key :mechanism/reaches-back
     :offenders [?from ?to ?m]
     :where [(reached-by ?m ?r) (in-part ?from ?m) (ns-depends ?from ?to) (in-region ?to ?r)
             (not (in-part ?to ?m))]})

  (law "a mechanism that says who reaches it is reached by no other"
    ;; Needs only the mechanism placed, so a caller in no region is held to it too.
    {:scope :global
     :key :mechanism/closed
     :offenders [?from ?to ?m]
     :rules [[(open-to ?ns ?m) (reached-by ?m ?r) (in-region ?ns ?r)]]
     :where [(reached-by ?m ?_r) (in-part ?to ?m) (ns-depends ?from ?to)
             (not (open-to ?from ?m))]}))

(defstructure Adapter
  "The system's connection to one kind of outside: a way work begins (Cockburn's driving adapter), which
   turns a stimulus into a Domain call, or a system work reaches (his driven one). It passes work to
   another adapter only where `:passes-to` says so."
  {:sits-in [:? Region]
   :passes-to [:* Adapter]}
  (sub Area)

  (law "an adapter reaches another of its region only where it passes work to it"
    {:scope :global
     :key :adapter/undeclared-pass
     :offenders [?from ?to ?a ?b]
     :rules [[(passes ?a ?b) (is ?a ::Adapter) (passes-to ?a ?b)]]
     :where [(ns-depends ?from ?to) (in-part ?from ?a) (in-part ?to ?b)
             [(not= ?a ?b)] (is ?a ::Adapter) (is ?b ::Adapter)
             ;; Between two regions the regions' own edges decide.
             (sits-in ?a ?home) (sits-in ?b ?home)
             (not (passes ?a ?b))]})

  ;; What follows ranges over every area, and is stated here because a law needs one home.

  (law "code has only the resources its area lists"
    ;; What a resource is started from is the runner's to hand over, whichever area starts it.
    {:scope :global
     :key :resource/not-allowed
     :offenders [?ns ?r ?f]
     :where [(uses-resource ?f ?r) (child ?ns ?f) (not (may-have-resource ?ns ?r)) (not-join [?f] (starts-resource ?f ?_r))]})

  (law "who calls a function that takes a resource takes it too"
    ;; One call at a time, so it climbs by itself: a caller that starts to take the resource is what
    ;; the law asks about next. It ends where resources are injected. Holding the loan is not enough:
    ;; a step that calls an operation would open a second unit of work inside the first.
    {:scope :global
     :key :resource/not-handed
     :offenders [?ns ?r ?f ?g]
     :where [(takes-resource ?g ?r) (calls ?f ?g) (not (takes-resource ?f ?r)) (child ?ns ?f) (not (injects-resources ?ns))
             ;; Calling one that starts a resource is a mistake of its own, below.
             (not-join [?g] (starts-resource ?g ?_made))]})

  (law "who calls a function that takes a loan holds the loan or its resource"
    ;; Injecting is no way out: what is handed out there is resources, and a loan ends with a call.
    {:scope :global
     :key :resource/not-lent
     :offenders [?ns ?r ?f ?g]
     :where [(borrows-resource ?g ?r) (calls ?f ?g) (not (takes-resource ?f ?r)) (not (borrows-resource ?f ?r)) (child ?ns ?f)]})

  (law "the code has the functions a resource names"
    ;; With a name nothing answers to, nobody would own the resource, and what it lends would go unread.
    {:scope :global
     :key :resource/no-such-function
     :offenders [?r ?in ?own]
     :rules [[(run-by ?r ?n) (start ?r ?n)] [(run-by ?r ?n) (stop ?r ?n)]]
     :where [(is ?r :fukan.common.vocab.code.resource/Resource) (run-by ?r ?n) [?n :val/in ?in] (is ?n :fukan.common.vocab.code.resource/FnName) [?n :val/own ?own]
             (not-join [?n] (fn-named ?n ?_f))]})

  (law "no code starts a resource itself"
    ;; Who calls the start function has one of its own, which nobody hands on or stops.
    {:scope :global
     :key :resource/started-by-hand
     :offenders [?ns ?r ?f]
     :where [(starts-resource ?g ?r) (calls ?f ?g) (child ?ns ?f)]})

  (law "what an area lists, a system hands out"
    {:scope :global
     :key :resource/not-registered
     :offenders [?a ?r]
     :where [(resources ?a ?r) (not-join [?r] (registers ?_s ?r))]})

  (law "a system says what it hands out and nothing else"
    ;; It stands between areas that may not reach each other. Anything else in it would be a way round that.
    {:scope :global
     :key :system/holds-more
     :offenders [?s ?also]
     :where [(is ?s :fukan.common.vocab.code.resource/Registry) [?s :val/also ?also]]})

  (law "a running system is taken apart only where resources are injected"
    ;; Code that is given a system instead of its resources would not say what it needs.
    {:scope :global
     :key :system/unpacked-elsewhere
     :offenders [?ns]
     :where [(is ?u :fukan.common.vocab.code.resource/Unpacking) [?u :val/in ?in]
             (is ?ns :fukan.common.extraction.clojure.module/Ns) [?ns :entity/name ?in]
             (not (injects-resources ?ns))]})

  (law "two resources have two names"
    ;; A signature says no more than the name, and so does the key a running system keeps one under.
    {:scope :global
     :key :resource/one-name-for-two
     :offenders [?name ?r ?other]
     :where [(is ?r :fukan.common.vocab.code.resource/Resource) (is ?other :fukan.common.vocab.code.resource/Resource)
             [?r :entity/name ?name] [?other :entity/name ?name] [(< ?r ?other)]]}))

(defrelation :held-by
  "?e is held by ?h: a part by the region it sits in, a region or a grouping by what collects it. What
   holds an element is what its home is beneath, whichever kind of holder it is (`design.homes`)."
  [?e ?h]
  [(sits-in ?e ?h)]
  [(contains ?h ?e) (is ?h ::region/Region)]
  [(contains ?h ?e) (is ?h ::grouping/Grouping)])

(defrelation :region-part
  "?p is a part of a region: an area that is no region itself."
  [?p]
  [(is ?p ::region/Area) (not (is ?p ::region/Region))])

(defrelation :part-claims
  "Part ?r claims namespace ?ns by the prefix ?p, as `region-claims` reads a Region's. `claimable` is
   fukan's: the namespaces a prefix claims, looked up."
  [?ns ?r ?p]
  [(region-part ?r) (prefix ?r ?px) [?px :val/value ?p] (is ?px ::region/NsPrefix) (claimable ?p ?ns)])

(defrelation :part-claim-outranked
  "The claim prefix ?p makes on namespace ?ns is outranked: a longer prefix claims ?ns too, for
   another part or for a region."
  [?ns ?p]
  [(part-claims ?ns ?_r ?p) (region-claims ?ns ?_r2 ?p2)
   (longer? ?p2 ?p)]
  [(part-claims ?ns ?_r ?p) (part-claims ?ns ?_r2 ?p2)
   (longer? ?p2 ?p)])

(defrelation :in-part
  "Namespace ?ns is in the part ?r."
  [?ns ?r]
  [(part-claims ?ns ?r ?p) (not (part-claim-outranked ?ns ?p))])

(defrelation :area-of
  "The code of namespace ?ns is in the area ?a: its region, or its part of one."
  [?ns ?a]
  [(in-region ?ns ?a)]
  [(in-part ?ns ?a)])

(defrelation :injects-resources
  "Namespace ?ns is where resources are taken out of the running system and handed on."
  [?ns]
  [(in-region ?ns ?r) [?r :val/injects true] (is ?r ::region/Region)])

(defrelation :fn-named
  "The function ?f is the one the name ?n is of."
  [?n ?f]
  [[?n :val/in ?in] (is ?n :fukan.common.vocab.code.resource/FnName) [?n :val/own ?own] [?ns :entity/name ?in] (child ?ns ?f) [?f :entity/name ?own]])

(defrelation :starts-resource
  "The function ?f makes the resource ?r."
  [?f ?r]
  [(is ?r :fukan.common.vocab.code.resource/Resource) (start ?r ?n) (fn-named ?n ?f)])

(defrelation :owns-resource
  "The resource ?r is of the area ?a. Open: a project may say so of one the code does not start yet.")

(defrelation :starts-in
  "The function that starts the resource ?r is in the area ?a: a part, or a region where it is in no part.
   The rest of a part's region has no more claim to ?r than anybody else."
  (:sub :owns-resource)
  [?a ?r]
  [(starts-resource ?f ?r) (child ?ns ?f) (in-part ?ns ?a)]
  [(starts-resource ?f ?r) (child ?ns ?f) (in-region ?ns ?a) (not-join [?ns] (in-part ?ns ?_part))])

(defrelation :may-have-resource
  "Code in namespace ?ns may have the resource ?r: an area it is in lists it or owns it, or it is where
   resources are injected and a system hands ?r out."
  [?ns ?r]
  [(area-of ?ns ?a) (resources ?a ?r)]
  [(area-of ?ns ?a) (owns-resource ?a ?r)]
  [(injects-resources ?ns) (registers ?_s ?r)])

(defrelation :declared-signature
  "?sig says what ?f takes and answers: its own signature, or, where ?f supplies a surface another
   function declares (a multimethod's method), that function's."
  [?f ?sig]
  [(signature ?f ?sig)]
  [(fulfils ?f ?g) (signature ?g ?sig)])

(defrelation :takes-resource
  "The declared signature of the function ?f takes the resource ?r."
  [?f ?r]
  [(is ?r :fukan.common.vocab.code.resource/Resource) (names-type ?s ?r) (signature-in ?sig ?s) (declared-signature ?f ?sig)])

(defrelation :uses-resource
  "The function ?f has the resource ?r. Open: a project may say where its code still has one without being
   handed it.")

(defrelation :is-handed-resource
  "The function ?f takes the resource ?r, or opens it."
  (:sub :uses-resource)
  [?f ?r]
  [(takes-resource ?f ?r)]
  [(opens-resource ?f ?_g ?r)])

(defrelation :is-resource-name
  "?name is a resource's, so the type it names is no loan."
  [?name]
  [(is ?r :fukan.common.vocab.code.resource/Resource) [?r :entity/name ?name]])

(defrelation :lent-type
  "The resource ?r lends what signatures call ?t: a function of its area takes ?r and a function, and hands
   that function a ?t."
  [?r ?t]
  [(takes-resource ?g ?r) (child ?ns ?g) (area-of ?ns ?a) (owns-resource ?a ?r)
   (signature ?g ?sig) (signature-in ?sig ?work) (signature-in ?work ?s) [?s :val/ref ?t] (is ?s :fukan.common.typing.malli/Schema) (not (is-resource-name ?t))])

(defrelation :lends-resource
  "The function ?g opens the resource ?r: it is of the area that owns it, and takes a function that takes
   what the resource lends."
  [?g ?r]
  [(lent-type ?r ?t) [?s :val/ref ?t] (is ?s :fukan.common.typing.malli/Schema) (signature-in ?work ?s) (signature-in ?sig ?work)
   (signature ?g ?sig) (child ?ns ?g) (area-of ?ns ?a) (owns-resource ?a ?r)])

(defrelation :borrows-resource
  "The declared signature of the function ?f takes what the resource ?r lends."
  [?f ?r]
  [(lent-type ?r ?t) [?s :val/ref ?t] (is ?s :fukan.common.typing.malli/Schema) (signature-in ?sig ?s) (declared-signature ?f ?sig)])

(defrelation :opens-resource
  "The function ?f opens the resource ?r through ?g, from outside the area that owns it."
  [?f ?g ?r]
  [(lends-resource ?g ?r) (calls ?f ?g) (not (lends-resource ?f ?r))])
