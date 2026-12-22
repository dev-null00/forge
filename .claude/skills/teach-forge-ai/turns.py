#!/usr/bin/env python3
"""Reads turns of a recorded game: turns.py GAME_FOLDER [FROM [TO]] [-d DECK]

Before each of the deck's turns it prints its life, hand, board and graveyard, then the log without
phases. With -d only the turns of that deck are printed (with everybody's plays in them)."""
import argparse, json, os, re

a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
a.add_argument('folder')
a.add_argument('first', type=int, nargs='?', default=1)
a.add_argument('last', type=int, nargs='?')
a.add_argument('-d', '--deck')
o = a.parse_args()
last = o.last or (o.first if o.first > 1 else 999)
cards, names, decks, zones, turn, on, head, recent = {}, [], [], {}, 0, False, None, {}


def cardsIn(zone):
    out = {}
    lands = 0
    for x in zones.get(zone, []):
        c = cards.get(x.get('card'))
        if not c:
            continue
        if zone.startswith('Battlefield') and 'Land' in c['types'] and 'Creature' not in c['types']:
            lands += 1
        else:
            out[c['name']] = out.get(c['name'], 0) + 1
    text = ', '.join(n + (f' x{k}' if k > 1 else '') for n, k in out.items())
    return (f'{lands} lands, ' if lands else '') + text


def flush():
    for text, k in recent.items():
        print('  ' + text + (f'  (x{k})' if k > 1 else ''))
    recent.clear()


def show(line):
    """Merges the lines of a loop: one that is among the last few is counted instead of printed again."""
    if line not in recent and len(recent) >= 6:
        text = next(iter(recent))
        k = recent.pop(text)
        print('  ' + text + (f'  (x{k})' if k > 1 else ''))
    recent[line] = recent.pop(line, 0) + 1


def header():
    global head
    if head is not None:
        p = zones.get(f'player{head}', {})
        print(f"\n== Turn {turn} {decks[head]}  life {p.get('life')}  library {p.get('library')}")
        for z in ('Hand', 'Battlefield', 'Graveyard'):
            print(f'   {z}: {cardsIn(z + str(head))}')
        head = None


for line in open(os.path.join(o.folder, 'game.jsonl'), encoding='utf-8'):
    d = json.loads(line)
    if d['type'] == 'game':
        names, decks = [p['name'] for p in d['players']], [p['deck'] for p in d['players']]
    elif d['type'] == 'card':
        cards[d['number']] = d
    elif d['type'] == 'state':
        zones.update(d['set'])
    elif d['type'] == 'log':
        text = re.sub(r' \(\d+\)', '', d['text'])
        if d['kind'] == 'TURN':
            flush()
            turn += 1
            who = next((i for i, n in enumerate(names) if d['text'].endswith(f'({n})')), None)
            on = who is not None and o.first <= turn <= last and (not o.deck or o.deck.lower() in decks[who].lower())
            head = who if on else None
        elif on and d['kind'] not in ('PHASE', 'STACK_RESOLVE'):
            header()
            for n, k in zip(names, decks):
                text = text.replace(n, k)
            for part in text.split('\n'):
                show(part[:220])
flush()
