:- encoding(utf8).

:- use_module(library(socket)).
:- use_module(library(readutil)).
:- use_module(library(lists)).

my_name('PrologBot').
server_host(localhost).
server_port(5555).
move_delay(0.5).

:- dynamic wall/2.
:- dynamic coin/2.
:- dynamic player/4.
:- dynamic game_over/1.

reset_world :-
    retractall(wall(_, _)),
    retractall(coin(_, _)),
    retractall(player(_, _, _, _)),
    retractall(game_over(_)).

server_msg(wall(X, Y)) -->
    "Wall is at ", num(X), " ", num(Y), ".".

server_msg(coin(X, Y)) -->
    "Coin is at ", num(X), " ", num(Y), ".".

server_msg(end_of_status) -->
    "End of status.".

server_msg(game_over(Name)) -->
    "Game over. Winner is ", word(Name), ".".

server_msg(player(Name, X, Y, C)) -->
    "Player ", word(Name), " is at ", num(X), " ", num(Y),
    " with ", num(C), " coins.".

server_msg(left(Name)) -->
    "Player ", word(Name), " left.".

server_msg(moved(Name, X, Y)) -->
    word(Name), " moved to ", num(X), " ", num(Y), ".".

server_msg(took(Name, X, Y)) -->
    word(Name), " took coin at ", num(X), " ", num(Y), ".".

num(N) -->
    digits(Ds),
    { Ds \= [], number_codes(N, Ds) }.

digits([D | T]) --> digit(D), digits(T).
digits([])      --> [].

digit(D) --> [D], { code_type(D, digit) }.

word(Name) -->
    name_chars(Cs),
    { Cs \= [], atom_codes(Name, Cs) }.

name_chars([C | T]) --> name_char(C), name_chars(T).
name_chars([])      --> [].

name_char(C) --> [C], { code_type(C, alnum) }.
name_char(0'_) --> "_".
name_char(0'-) --> "-".

parse_line(Line, Event) :-
    string_codes(Line, Codes),
    phrase(server_msg(Event), Codes),
    !.
parse_line(Line, unknown(Line)).

handle(wall(X, Y)) :-
    retractall(wall(X, Y)),
    assertz(wall(X, Y)).

handle(coin(X, Y)) :-
    retractall(coin(X, Y)),
    assertz(coin(X, Y)).

handle(player(Name, X, Y, C)) :-
    retractall(player(Name, _, _, _)),
    assertz(player(Name, X, Y, C)).

handle(moved(Name, X, Y)) :-
    old_coins(Name, C),
    retractall(player(Name, _, _, _)),
    assertz(player(Name, X, Y, C)).

handle(took(Name, X, Y)) :-
    retractall(coin(X, Y)),
    old_coins(Name, C),
    C1 is C + 1,
    retractall(player(Name, _, _, _)),
    assertz(player(Name, X, Y, C1)).

handle(left(Name)) :-
    retractall(player(Name, _, _, _)).

handle(game_over(Name)) :-
    assertz(game_over(Name)).

handle(end_of_status).

handle(unknown(Line)) :-
    format("[сервер] ~w~n", [Line]).

old_coins(Name, C) :-
    player(Name, _, _, C),
    !.
old_coins(_, 0).

step(north, X, Y, X, Y1) :- Y1 is Y - 1.
step(south, X, Y, X, Y1) :- Y1 is Y + 1.
step(west,  X, Y, X1, Y) :- X1 is X - 1.
step(east,  X, Y, X1, Y) :- X1 is X + 1.

free_cell(X, Y) :-
    between(0, 9, X),
    between(0, 9, Y),
    \+ wall(X, Y),
    \+ other_player_at(X, Y).

other_player_at(X, Y) :-
    my_name(Me),
    player(Other, X, Y, _),
    Other \== Me.

heuristic(X, Y, H) :-
    findall(D,
            ( coin(CX, CY), D is abs(X - CX) + abs(Y - CY) ),
            Ds),
    min_list(Ds, H).

astar(SX, SY, Path) :-
    heuristic(SX, SY, H),
    search([H-node(SX, SY, 0, [])], [], RevPath),
    reverse(RevPath, Path).

search([], _, _) :-
    !,
    fail.
search([_-node(X, Y, _, Path) | _], _, Path) :-
    coin(X, Y),
    !.
search([_-node(X, Y, _, _) | Rest], Closed, Result) :-
    memberchk(X-Y, Closed),
    !,
    search(Rest, Closed, Result).
search([_-node(X, Y, G, Path) | Rest], Closed, Result) :-
    G1 is G + 1,
    findall(F-node(NX, NY, G1, [Dir | Path]),
            ( step(Dir, X, Y, NX, NY),
              free_cell(NX, NY),
              \+ memberchk(NX-NY, Closed),
              heuristic(NX, NY, H),
              F is G1 + H ),
            Children),
    append(Rest, Children, Open),
    keysort(Open, SortedOpen),
    search(SortedOpen, [X-Y | Closed], Result).

next_move(Dir) :-
    my_name(Me),
    player(Me, X, Y, _),
    coin(_, _),
    astar(X, Y, [Dir | _]).

main :-
    reset_world,
    server_host(Host),
    server_port(Port),
    tcp_socket(Socket),
    tcp_connect(Socket, Host:Port),
    tcp_open_socket(Socket, In, Out),
    set_stream(In, encoding(utf8)),
    set_stream(Out, encoding(utf8)),
    format("Подключились к ~w:~w~n", [Host, Port]),
    my_name(Me),
    send(Out, "join ~w", [Me]),
    load_status(In),
    format("Карта загружена, начинаем игру~n"),
    game_loop(In, Out),
    close(In),
    close(Out).

send(Out, Format, Args) :-
    format(Out, Format, Args),
    nl(Out),
    flush_output(Out).

read_and_handle(In, Event) :-
    read_line_to_string(In, Line),
    (   Line == end_of_file
    ->  Event = game_over(disconnected),
        handle(Event)
    ;   split_string(Line, "", " \r\t", [Clean]),
        parse_line(Clean, Event),
        handle(Event)
    ).

load_status(In) :-
    read_and_handle(In, Event),
    (   Event == end_of_status
    ->  true
    ;   game_over(_)
    ->  true
    ;   load_status(In)
    ).

game_loop(_, _) :-
    game_over(Winner),
    !,
    format("Игра окончена. Победитель: ~w~n", [Winner]).
game_loop(In, Out) :-
    move_delay(Delay),
    sleep(Delay),
    read_pending(In),
    (   game_over(_)
    ->  true
    ;   next_move(Dir)
    ->  send(Out, "go ~w", [Dir])
    ;   true
    ),
    game_loop(In, Out).

read_pending(In) :-
    wait_for_input([In], Ready, 0),
    (   Ready == []
    ->  true
    ;   read_and_handle(In, _),
        (   game_over(_)
        ->  true
        ;   read_pending(In)
        )
    ).
