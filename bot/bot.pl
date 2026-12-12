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
