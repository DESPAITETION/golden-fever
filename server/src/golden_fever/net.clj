(ns golden-fever.net
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [golden-fever.game :as game]
            [org.httpkit.server :as http])
  (:import [java.io BufferedReader BufferedWriter IOException]
           [java.net ServerSocket Socket SocketException]
           [java.util Locale]
           [java.util.concurrent ArrayBlockingQueue]))

(def ^:private max-command-size 4096)

(def ^:private directions
  {"north" :north, "south" :south, "east" :east, "west" :west})

(defn- parse-command [message]
  (if (string? message)
    (let [[^String command argument] (str/split (str/trim message) #"\s+" 2)]
      (case (.toLowerCase command Locale/ROOT)
        "join" (if (and (seq argument) (not (re-find #"[\p{Cc}\p{Zl}\p{Zp}]" argument)))
                 [:join argument]
                 [:error "Usage: join <name>."])
        "go" (if-let [direction (and argument (directions (.toLowerCase ^String argument Locale/ROOT)))]
               [:go direction]
               [:error "Usage: go north|south|east|west."])
        "status" (if argument [:error "Usage: status."] [:status])
        [:error "Unknown command. Use join <name>, go <direction> or status."]))
    [:error "Send commands as text."]))

(defn- register! [clients connection send! close!]
  (locking clients
    (when @clients
      (swap! clients assoc connection {:send! send! :close! close!})
      true)))

(defn- broadcast! [clients lines]
  (when (seq lines)
    (doseq [{:keys [send!]} (vals @clients)]
      (send! lines))))

(defn- disconnect! [clients connection]
  (locking clients
    (when-let [{:keys [player]} (get @clients connection)]
      (swap! clients dissoc connection)
      (when player
        (let [{:keys [broadcast]} (game/leave-player! player)]
          (broadcast! clients (conj (vec broadcast) (str "Player " player " left."))))))))

(defn- handle-command! [clients connection message]
  ;; Queue responses in the same order as the corresponding changes to the game.
  (locking clients
    (when-let [{:keys [player send!]} (get @clients connection)]
      (let [[command argument] (parse-command message)
            {:keys [ok reply broadcast]}
            (case command
              :join (if player
                      {:reply ["You have already joined."]}
                      (let [result (game/join-player! argument)]
                        (when (:ok result)
                          (swap! clients assoc-in [connection :player] argument))
                        result))
              :go (if player
                    (game/move-player! player argument)
                    {:reply ["You must join the game first."]})
              :status {:ok true :reply (game/get-status)}
              :error {:reply [argument]})
            reply (cond-> reply
                    (and ok (#{:join :status} command)) (conj "End of status."))]
        (when (seq reply)
          (send! reply))
        (broadcast! clients broadcast)))))

(defn- websocket-handler [clients request]
  (if (:websocket? request)
    ;; A client can send a command as soon as the handshake is written.
    (locking clients
      (http/as-channel
       request
       {:on-open (fn [channel]
                   (when (http/open? channel)
                     (when-not (register! clients channel
                                          #(http/send! channel (str/join "\n" %))
                                          #(http/close channel))
                       (http/close channel))))
        :on-receive (partial handle-command! clients)
        :on-close (fn [channel _] (disconnect! clients channel))}))
    {:status 426
     :headers {"Upgrade" "websocket" "Content-Type" "text/plain"}
     :body "Connect using WebSocket.\n"}))

(defn- start-thread! [name task]
  (doto (Thread. ^Runnable task ^String name)
    (.setDaemon true)
    (.start)))

(defn- read-command [^BufferedReader reader]
  (let [line (StringBuilder.)]
    (loop []
      (let [ch (.read reader)]
        (cond
          (= ch -1) nil
          (= ch 10) (.toString line)
          (= (.length line) max-command-size) (throw (IOException. "Command too long"))
          :else (do (.append line (char ch))
                    (recur)))))))

(defn- read-tcp! [clients ^Socket socket]
  (let [reader (io/reader (.getInputStream socket) :encoding "UTF-8")]
    (loop []
      (when-let [line (read-command reader)]
        (handle-command! clients socket line)
        (recur)))))

(defn- write-tcp! [^Socket socket ^ArrayBlockingQueue outbox]
  (let [^BufferedWriter writer (io/writer (.getOutputStream socket) :encoding "UTF-8")]
    (loop []
      (let [lines (.take outbox)]
        (when-not (= ::closed lines)
          (.write writer (str (str/join "\n" lines) "\n"))
          (.flush writer)
          (recur))))))

(defn- serve-tcp! [clients ^Socket socket]
  (let [outbox (ArrayBlockingQueue. 128)
        close! (fn []
                 (try
                   (.close socket)
                   (catch IOException _)
                   (finally
                     (.clear outbox)
                     (.offer outbox ::closed))))
        send! (fn [lines]
                (when-not (.offer outbox lines)
                  (close!)))
        run-io! (fn [task]
                  (try
                    (task)
                    (catch IOException _)
                    (finally
                      (close!)
                      (disconnect! clients socket))))]
    (if (register! clients socket send! close!)
      (do
        (start-thread! "golden-fever-tcp-reader" #(run-io! (fn [] (read-tcp! clients socket))))
        (start-thread! "golden-fever-tcp-writer" #(run-io! (fn [] (write-tcp! socket outbox)))))
      (close!))))

(defn- accept-tcp! [clients ^ServerSocket listener]
  (try
    (loop []
      (serve-tcp! clients (.accept listener))
      (recur))
    (catch SocketException error
      (when-not (.isClosed listener)
        (throw error)))))

(defn- stop-clients! [clients]
  (let [active (locking clients
                 (let [active (vals @clients)]
                   (reset! clients nil)
                   (doseq [{:keys [player]} active :when player]
                     (game/leave-player! player))
                   active))]
    (doseq [{:keys [close!]} active]
      (close!))))

(defn start!
  "Starts WebSocket and TCP listeners for the shared game world.
   Returns their bound ports and a function that stops both listeners."
  ([] (start! {}))
  ([{:keys [ws-port tcp-port] :or {ws-port 8080 tcp-port 5555}}]
   (let [clients (atom {})
         listener (ServerSocket. tcp-port)
         websocket (try
                     (game/init-game!)
                     (http/run-server (partial websocket-handler clients)
                                      {:port ws-port
                                       :max-ws max-command-size
                                       :legacy-return-value? false})
                     (catch Exception error
                       (.close listener)
                       (throw error)))
         stop! (fn []
                 (try
                   (stop-clients! clients)
                   (finally
                     (try
                       (.close listener)
                       (finally
                         (when-let [stopped (http/server-stop! websocket)]
                           @stopped))))))]
     (try
       (start-thread! "golden-fever-tcp-accept" #(accept-tcp! clients listener))
       {:ws-port (http/server-port websocket)
        :tcp-port (.getLocalPort listener)
        :stop! stop!}
       (catch Exception error
         (stop!)
         (throw error))))))
