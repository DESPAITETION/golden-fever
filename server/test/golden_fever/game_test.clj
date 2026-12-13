(ns golden-fever.game-test
  (:require [clojure.test :refer [deftest is testing]]
            [golden-fever.game :as game]))

(deftest map-generation-test
  (testing "Генерация карты заданного размера и связность всех свободных клеток"
    (game/init-game! 20 7)
    (dosync
     (is (= 20 (count @game/walls-ref)))
     (is (= 7 (count @game/coins-ref)))
     (is (empty? @game/players-ref))
     (is (nil? @game/winner-ref))
     (is (game/connected? @game/walls-ref)))))

(deftest player-movement-and-collisions-test
  (testing "Движение, блокировка стенами, выход за границы и столкновение игроков"
    (dosync
     (ref-set game/walls-ref #{[1 0]})
     (ref-set game/coins-ref #{[0 2]})
     (ref-set game/players-ref
              {"Alex" {:pos [0 0] :coins 0}
               "Bot"  {:pos [0 1] :coins 0}})
     (ref-set game/winner-ref nil))

    ;; Удар в стену справа [1 0]
    (is (= {:ok false :reply ["Blocked by a wall."] :broadcast []}
           (game/move-player! "Alex" :east)))

    ;; Выход за верхнюю границу поля
    (is (= {:ok false :reply ["Cannot move outside the board."] :broadcast []}
           (game/move-player! "Alex" :north)))

    ;; Столкновение с другим игроком на [0 1]
    (is (= {:ok false :reply ["Cell is occupied by another player."] :broadcast []}
           (game/move-player! "Alex" :south)))

    ;; Успешный шаг бота вниз и подбор последней монеты на [0 2]
    (let [res (game/move-player! "Bot" :south)]
      (is (:ok res))
      (is (= ["Bot moved to 0 2."
              "Bot took coin at 0 2."
              "Game over. Winner is Bot."]
             (:broadcast res)))
      (is (= "Bot" @game/winner-ref)))))

(deftest stm-concurrent-coin-race-test
  (testing "4 потока одновременно атакуют одну последнюю монету с разных сторон (50 раундов)"
    (dotimes [_ 50]
      (dosync
       (ref-set game/walls-ref #{})
       (ref-set game/coins-ref #{[5 5]})
       (ref-set game/players-ref
                {"North" {:pos [5 4] :coins 0}
                 "South" {:pos [5 6] :coins 0}
                 "West"  {:pos [4 5] :coins 0}
                 "East"  {:pos [6 5] :coins 0}})
       (ref-set game/winner-ref nil))

      (let [start-latch (java.util.concurrent.CountDownLatch. 1)
            moves       [["North" :south]
                         ["South" :north]
                         ["West"  :east]
                         ["East"  :west]]
            futures     (mapv (fn [[p-name dir]]
                                (future
                                  (.await start-latch)
                                  (game/move-player! p-name dir)))
                              moves)]
        ;; Одновременно отпускаем все 4 потока в одну миллисекунду
        (.countDown start-latch)
        (let [results     (mapv deref futures)
              ok-count    (count (filter :ok results))
              total-coins (dosync (reduce + (map :coins (vals @game/players-ref))))]
          (is (= 1 ok-count))
          (is (= 1 total-coins))
          (is (empty? @game/coins-ref))
          (is (some? @game/winner-ref)))))))