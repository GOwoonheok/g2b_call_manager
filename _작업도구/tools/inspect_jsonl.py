import json, sys, collections
path = sys.argv[1]
types = collections.Counter()
roles = collections.Counter()
blocks = collections.Counter()
first_keys = None
n = 0
with open(path, 'r', encoding='utf-8') as f:
    for line in f:
        line = line.strip()
        if not line:
            continue
        try:
            o = json.loads(line)
        except Exception as e:
            types['<bad json>'] += 1
            continue
        n += 1
        if first_keys is None:
            first_keys = sorted(o.keys())
        types[o.get('type')] += 1
        msg = o.get('message') or {}
        roles[msg.get('role')] += 1
        c = msg.get('content')
        if isinstance(c, list):
            for b in c:
                if isinstance(b, dict):
                    blocks[(msg.get('role'), b.get('type'))] += 1
        elif isinstance(c, str):
            blocks[(msg.get('role'), 'str')] += 1
print('lines', n)
print('top-level keys of first line:', first_keys)
print('types', dict(types))
print('roles', dict(roles))
print('blocks', {str(k): v for k, v in blocks.items()})
