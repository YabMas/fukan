(ns lending.core
  "The system the lending domain is declared for: a decider. `decide` takes a command and answers
   the events it emits; `evolve` folds one event into the state.")

(defn- accept [& events] {:events (vec events)})
(defn- refuse [reason] {:refused {:reason reason}})

(defmulti decide (fn [_state command] (:command command)))

(defmethod decide :lend [state {:keys [copy patron]}]
  (if (= :shelved (get-in state [:copies copy :status]))
    (accept {:event :lent :copy copy :patron patron})
    (refuse :not-shelved)))

(defmethod decide :return [state {:keys [copy]}]
  (if (= :lent (get-in state [:copies copy :status]))
    (accept {:event :returned :copy copy})
    (refuse :not-lent)))

(defmethod decide :report-lost [_ {:keys [copy]}]
  (accept {:event :lost :copy copy}))

(defmethod decide :place-hold [_ {:keys [hold patron copies]}]
  (accept {:event :hold-placed :hold hold :patron patron :copies copies}))

(defmethod decide :collect-hold [_ {:keys [hold]}]
  (accept {:event :hold-collected :hold hold}))

(defmethod decide :cancel-hold [_ {:keys [hold]}]
  (accept {:event :hold-cancelled :hold hold}))

(defmethod decide :bar [_ {:keys [patron]}]
  (accept {:event :barred :patron patron}))

(defmethod decide :lift-bar [_ {:keys [patron]}]
  (accept {:event :bar-lifted :patron patron :warned? true}))

(defmulti evolve (fn [_state event] (:event event)))

(defmethod evolve :lent [state {:keys [copy patron]}]
  (-> state
      (assoc-in [:copies copy :status] :lent)
      (assoc-in [:copies copy :lent-to] patron)))

(defmethod evolve :returned [state {:keys [copy]}]
  (update-in state [:copies copy] #(-> % (assoc :status :shelved) (dissoc :lent-to))))

(defmethod evolve :lost [state {:keys [copy]}]
  (assoc-in state [:copies copy :status] :lost))

(defmethod evolve :hold-placed [state {:keys [hold patron copies]}]
  (assoc-in state [:holds hold] {:id hold :patron patron :status :waiting :copies (set copies)}))

(defmethod evolve :hold-collected [state {:keys [hold]}]
  (assoc-in state [:holds hold :status] :collected))

(defmethod evolve :hold-cancelled [state {:keys [hold]}]
  (update state :holds dissoc hold))

(defmethod evolve :barred [state {:keys [patron]}]
  (assoc-in state [:patrons patron :barred?] true))

(defmethod evolve :bar-lifted [state {:keys [patron]}]
  (update-in state [:patrons patron] assoc :barred? false :warned? true))
