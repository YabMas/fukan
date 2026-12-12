(ns fixtures.observational.monitor
  "Monitoring marked ^:observational, and the functions around it.")

(def ^:private stats (atom {}))
(def ^:private cache (atom {}))

(defn ^:observational note!
  "Writes a run's cost down — its own swap! is not counted."
  [k]
  (swap! stats update k (fnil inc 0)))

(defn- ^:observational note-to-disk!
  "A private monitor writing a file — its own :io is not counted either."
  [s]
  (spit "/dev/null" s))

(defn ^:observational strict-note!
  "Monitoring that refuses: being observational exempts no :throws."
  [k]
  (when-not (keyword? k) (throw (ex-info "not a key" {:k k})))
  (swap! stats update k (fnil inc 0)))

(defn evict!
  "Real state, not monitoring."
  []
  (reset! cache {}))

(defn ^:observational note-and-evict!
  "A monitor that calls something stateful: that stays an edge its callers reach through."
  []
  (note! :evict)
  (evict!))

(defn only-notes
  "Calls a monitor and mutates nothing itself."
  []
  (note! :x)
  (note-to-disk! "x")
  42)

(defn notes-and-caches!
  "Calls a monitor AND writes its own state: its own swap! is its own."
  [k v]
  (note! :put)
  (swap! cache assoc k v))
