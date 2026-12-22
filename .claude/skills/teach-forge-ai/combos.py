#!/usr/bin/env python3
"""What the decks did in recorded games.

combos.py [-d DECK] [-v] FOLDER...

Every folder holds recordings (<game>/game.jsonl, written by `sim -R`). For each deck: wins, the games in
which an engine went off (a card cast, used or triggered 10 or more times in a turn), and for each combo of
ai-combos.txt that the deck holds, the number of games in which it was one card short, whole (in play, in the hand, in
the command zone, or in the graveyard for cards that work from there) and all in play.
-v also lists the turns in which a combo first was whole, to read there why it did not start.
"""
import argparse, collections, glob, json, os, re, statistics

HERE = os.path.dirname(os.path.abspath(__file__))
LIST = os.path.join(HERE, '../../../forge-gui/res/lists/ai-combos.txt')
ENGINE = 10


def combos(path=LIST):
    out = []
    for line in open(path, encoding='utf-8'):
        parts = [p.strip() for p in line.split('#')[0].split('|')]
        if len(parts) > 3 and parts[0] in ('win', 'build', 'lock'):
            out.append((parts[1], [set(s.split(' / ')) for s in parts[2:]]))
    return out


def play(path, known):
    """One game: a list of players with what they did."""
    cards, names, P, turn, who, wins = {}, [], [], 0, None, 0
    count, zones, winner = collections.Counter(), {}, None

    def close():
        for (i, name), k in count.items():
            if k >= ENGINE:
                P[i]['engines'].append((turn, name, k))
        count.clear()

    def look(i):
        play_, all_ = set(), set()
        for zone in ('Battlefield', 'Hand', 'Command', 'Graveyard'):
            for x in zones.get(zone + str(i), []):
                c = cards.get(x.get('card'))
                if not c:
                    continue
                if zone == 'Graveyard' and not ('Creature' in c['types'] and re.search(
                        r'(return|cast) [^.]*from your graveyard', c.get('text', ''), re.I)):
                    continue
                P[i]['seen'].add(c['name'])
                all_.add(c['name'])
                if zone == 'Battlefield':
                    play_.add(c['name'])
        for n, (_, slots) in enumerate(known):
            have, on = sum(bool(s & all_) for s in slots), sum(bool(s & play_) for s in slots)
            best = P[i]['combos'].setdefault(n, [None, None, None])
            for k, hit in enumerate((have >= len(slots) - 1, have == len(slots), on == len(slots))):
                if hit and best[k] is None:
                    best[k] = turn

    for line in open(path, encoding='utf-8'):
        d = json.loads(line)
        if d['type'] == 'game':
            names = [p['name'] for p in d['players']]
            P = [dict(deck=p['deck'], turns=0, spells=0, uses=0, engines=[], seen=set(), cast=collections.Counter(), combos={})
                 for p in d['players']]
        elif d['type'] == 'card':
            cards[d['number']] = d
        elif d['type'] == 'state':
            zones.update(d['set'])
            if who is not None and any(k.endswith(str(who)) for k in d['set']):
                look(who)
        elif d['type'] == 'log':
            text = d['text']
            i = next((i for i in sorted(range(len(names)), key=lambda i: -len(names[i])) if text.startswith(names[i] + ' ')), None)
            if d['kind'] == 'TURN':
                close()
                turn += 1
                m = re.search(r'\((.+)\)$', text)
                who = names.index(m[1]) if m and m[1] in names else None
                if who is not None:
                    P[who]['turns'] += 1
            elif d['kind'] == 'STACK_ADD' and i is not None:
                m = re.match(r'(cast|triggered|activated) (.+?)(?: targeting .*)?$', text[len(names[i]) + 1:])
                if m:
                    count[(i, m[2])] += 1
                    if m[1] == 'cast':
                        P[i]['spells'] += 1
                        P[i]['cast'][m[2]] += 1
                    elif m[1] == 'activated':
                        P[i]['uses'] += 1
            elif d['kind'] == 'GAME_OUTCOME' and i is not None and 'has won' in text:
                winner, wins = i, wins + 1
    close()
    if wins > 1:
        winner = None  # cut off by the clock: Forge reports a win for everybody
    return dict(path=path, turns=turn, winner=winner, players=P)


def main():
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    a.add_argument('folders', nargs='+')
    a.add_argument('-d', '--deck', help='only decks whose name contains this')
    a.add_argument('-v', '--verbose', action='store_true')
    a.add_argument('-l', '--list', default=LIST, help='another combo list')
    o = a.parse_args()
    known = combos(o.list)
    paths = sorted(p for f in o.folders for p in glob.glob(os.path.join(f, '**/game.jsonl'), recursive=True))
    games = [play(p, known) for p in paths]
    done = [g for g in games if g['winner'] is not None]
    print(f'{len(done)} finished games of {len(games)}')
    if not done:
        return
    turns = [g['turns'] for g in done]
    print(f'won on turn {statistics.median(turns):.0f} (median), {min(turns)}-{max(turns)}')
    own = [g['players'][g['winner']]['turns'] for g in done]
    print(f"the winner's own turns: {statistics.mean(own):.1f} on average, {statistics.median(own):.0f} median")
    for seat, first in enumerate(done[0]['players']):
        if o.deck and o.deck.lower() not in first['deck'].lower():
            continue
        mine = [(n, g, g['players'][seat]) for n, g in enumerate(done, 1)]
        own = max(1, sum(p['turns'] for _, _, p in mine))
        fired = [(n, g, p) for n, g, p in mine if p['engines']]
        print(f"\n{first['deck']}: {sum(g['winner'] == seat for g in done)} wins, engine in {len(fired)} of {len(done)} games, "
              f"{sum(p['spells'] for _, _, p in mine) / own:.2f} spells and {sum(p['uses'] for _, _, p in mine) / own:.2f} activations a turn")
        for n, g, p in fired:
            t, name, k = max(p['engines'], key=lambda e: e[2])
            print(f"  game {n} turn {t}: {name} x{k}{'  WON' if g['winner'] == seat else ''}")
        seen = set().union(*(p['seen'] for _, _, p in mine))
        for k, (name, slots) in enumerate(known):
            if not all(s & seen for s in slots):
                continue
            f = lambda j: [(n, p['combos'][k][j]) for n, _, p in mine if k in p['combos'] and p['combos'][k][j]]
            print(f'  {name}: one short {len(f(0))}, whole {len(f(1))}, in play {len(f(2))}')
            if o.verbose:
                for n, t in f(1):
                    on = dict(f(2)).get(n)
                    print(f"    game {n}: whole on turn {t}{f', in play on {on}' if on else ''}")
    if o.verbose:
        print()
        for n, g in enumerate(done, 1):
            print(f"game {n}: {os.path.dirname(g['path'])}")


if __name__ == '__main__':
    main()
