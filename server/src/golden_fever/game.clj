(ns golden-fever.game
  (:require [clojure.set :as set]))

;; --- Константы игрового мира ---

(def grid-size 10)
(def default-wall-count 15)
(def default-coin-count 5)

(def all-cells
  (set (for [x (range grid-size)
             y (range grid-size)]
         [x y])))

(def directions
  {:north [0 -1]
   :south [0  1]
   :west  [-1 0]
   :east  [1  0]})

;; --- Общее состояние мира (STM Refs) ---

(def walls-ref   (ref #{}))  ; множество стен: #{[x y] ...}
(def coins-ref   (ref #{}))  ; множество монет: #{[x y] ...}
(def players-ref (ref {}))   ; игроки: {"Alex" {:pos [x y] :coins 0}}
(def winner-ref  (ref nil))  ; имя победителя или nil

;; --- Чистые функции (без побочных эффектов и без мутаций) ---

(defn in-bounds? [[x y]]
  (and (<= 0 x (dec grid-size))
       (<= 0 y (dec grid-size))))

(defn next-pos [[x y] dir]
  (when-let [[dx dy] (get directions dir)]
    [(+ x dx) (+ y dy)]))

(defn neighbors [[x y]]
  (->> (vals directions)
       (map (fn [[dx dy]] [(+ x dx) (+ y dy)]))
       (filter in-bounds?)))

(defn connected?
  "Проверяет через BFS, что от любой свободной клетки можно дойти до любой другой."
  [walls]
  (let [free-cells (set/difference all-cells walls)
        start      (first free-cells)]
    (if (nil? start)
      false
      (loop [frontier #{start}
             visited  #{start}]
        (if (empty? frontier)
          (= (count visited) (count free-cells))
          (let [next-cells (->> frontier
                                (mapcat neighbors)
                                (remove #(or (walls %) (visited %)))
                                set)]
            (recur next-cells (set/union visited next-cells))))))))

(defn generate-walls
  "Генерирует стены, отбрасывая варианты с замкнутыми участками."
  [wall-count]
  (loop []
    (let [candidate (->> all-cells shuffle (take wall-count) set)]
      (if (connected? candidate)
        candidate
        (recur)))))

(defn generate-coins
  "Раскладывает монеты только по свободным от стен клеткам."
  [walls coin-count]
  (->> (set/difference all-cells walls)
       shuffle
       (take coin-count)
       set))

(defn render-map
  "Вспомогательная отрисовка карты в консоль для отладки (# — стена, $ — монета)."
  [walls coins]
  (doseq [y (range grid-size)]
    (println
     (apply str
            (for [x (range grid-size)]
              (cond
                (walls [x y]) "# "
                (coins [x y]) "$ "
                :else         ". "))))))
;; --- Вспомогательная функция для STM ---

(defn occupied-positions
  "Возвращает множество координат, занятых игроками."
  [players]
  (->> players vals (map :pos) set))

;; --- Публичный API для сетевого модуля (net.clj) ---

(defn get-status
  "Возвращает согласованный снимок мира в формате протокола README.md."
  []
  (dosync
   (let [walls   (sort @walls-ref)
         coins   (sort @coins-ref)
         players (sort-by key @players-ref)
         winner  @winner-ref]
     (cond-> []
       true   (into (map (fn [[x y]] (str "Wall is at " x " " y ".")) walls))
       true   (into (map (fn [[x y]] (str "Coin is at " x " " y ".")) coins))
       true   (into (map (fn [[p-name {[x y] :pos, score :coins}]]
                           (str "Player " p-name " is at " x " " y " with " score " coins."))
                         players))
       winner (conj (str "Game over. Winner is " winner "."))))))

(defn init-game!
  "Генерирует новый лабиринт и атомарно сбрасывает все 4 ref."
  ([] (init-game! default-wall-count default-coin-count))
  ([wall-count coin-count]
   ;; Тяжелую генерацию делаем ДО dosync, чтобы внутри транзакции была только запись
   (let [new-walls (generate-walls wall-count)
         new-coins (generate-coins new-walls coin-count)]
     (dosync
      (ref-set walls-ref new-walls)
      (ref-set coins-ref new-coins)
      (ref-set players-ref {})
      (ref-set winner-ref nil))
     {:ok true :reply (get-status) :broadcast []})))

(defn join-player!
  "Добавляет нового игрока на случайную свободную клетку."
  [player-name]
  (dosync
   (let [winner  @winner-ref
         players @players-ref
         walls   @walls-ref
         coins   @coins-ref]
     (cond
       winner
       {:ok false :reply [(str "Game over. Winner is " winner ".")] :broadcast []}

       (contains? players player-name)
       {:ok false :reply ["Player with this name already exists."] :broadcast []}

       :else
       (let [taken      (set/union walls coins (occupied-positions players))
             free-cells (vec (set/difference all-cells taken))]
         (if (empty? free-cells)
           {:ok false :reply ["No free cells available."] :broadcast []}
           (let [[x y :as pos] (rand-nth free-cells)]
             (alter players-ref assoc player-name {:pos pos :coins 0})
             {:ok true
              :reply (get-status)
              :broadcast [(str "Player " player-name " is at " x " " y " with 0 coins.")]})))))))

(defn leave-player!
  "Удаляет игрока с карты при отключении."
  [player-name]
  (dosync
   (alter players-ref dissoc player-name)
   {:ok true :reply [] :broadcast []}))

(defn move-player!
  "Атомарно двигает игрока, проверяет коллизии, забирает монету и определяет победителя."
  [player-name dir]
  (dosync
   (let [winner   @winner-ref
         players  @players-ref
         player   (get players player-name)
         target   (when player (next-pos (:pos player) dir))
         walls    @walls-ref
         coins    @coins-ref
         occupied (occupied-positions (dissoc players player-name))]
     (cond
       winner
       {:ok false :reply [(str "Game over. Winner is " winner ".")] :broadcast []}

       (nil? player)
       {:ok false :reply ["You must join the game first."] :broadcast []}

       (nil? target)
       {:ok false :reply ["Unknown direction."] :broadcast []}

       (not (in-bounds? target))
       {:ok false :reply ["Cannot move outside the board."] :broadcast []}

       (contains? walls target)
       {:ok false :reply ["Blocked by a wall."] :broadcast []}

       (contains? occupied target)
       {:ok false :reply ["Cell is occupied by another player."] :broadcast []}

       :else
       (let [[tx ty]        target
             took-coin?     (contains? coins target)
             updated-player (cond-> (assoc player :pos target)
                              took-coin? (update :coins inc))
             new-players    (assoc players player-name updated-player)
             new-coins      (if took-coin? (disj coins target) coins)
             game-finished? (empty? new-coins)
             new-winner     (when game-finished?
                              (key (apply max-key (comp :coins val) new-players)))
             events         (cond-> [(str player-name " moved to " tx " " ty ".")]
                              took-coin?     (conj (str player-name " took coin at " tx " " ty "."))
                              game-finished? (conj (str "Game over. Winner is " new-winner ".")))]
         (alter players-ref assoc player-name updated-player)
         (when took-coin?
           (alter coins-ref disj target))
         (when game-finished?
           (ref-set winner-ref new-winner))
         {:ok true :reply [] :broadcast events})))))

(defn render-world
  "Отладочная печать живого мира из ref-ов (первая буква имени = игрок)."
  []
  ;; Снимок читаем внутри dosync, а вывод в консоль (I/O) делаем строго снаружи
  (let [[walls coins players winner]
        (dosync [@walls-ref @coins-ref @players-ref @winner-ref])
        pos->char (into {}
                        (map (fn [[p-name {:keys [pos]}]]
                               [pos (first p-name)])
                             players))]
    (doseq [y (range grid-size)]
      (println
       (apply str
              (for [x (range grid-size)]
                (cond
                  (walls [x y])     "# "
                  (pos->char [x y]) (str (pos->char [x y]) " ")
                  (coins [x y])     "$ "
                  :else             ". ")))))
    (println "Players:" players)
    (when winner (println "Winner:" winner))))                