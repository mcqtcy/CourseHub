# -*- coding: utf-8 -*-
"""轻量检索：CJK bigram + 英文/数字词；BM25 与 TF-IDF 余弦两路归一化后等权融合。

与 ProjectQA_RAG 的检索思路一致（自研、零第三方依赖），针对几十条用例/缺陷的小知识库。
"""
import math
import re
from collections import Counter

_ASCII = re.compile(r"[a-z0-9_./-]{2,}")
_CJK = re.compile(r"[\u4e00-\u9fff]+")
K1, B = 1.5, 0.75


def tokenize(text):
    t = text.lower()
    toks = ["w:" + w for w in _ASCII.findall(t)]
    for seg in _CJK.findall(t):
        if len(seg) == 1:
            toks.append("c:" + seg)
        else:
            toks.extend("c:" + seg[i:i + 2] for i in range(len(seg) - 1))
    return toks


class BM25Index:
    def __init__(self, docs):
        self.docs = docs
        self.tfs = []
        self.lens = []
        df = Counter()
        for d in docs:
            tf = Counter(tokenize(d.get("text", "") + " " + d.get("title", "")))
            self.tfs.append(tf)
            self.lens.append(sum(tf.values()))
            for tok in tf:
                df[tok] += 1
        n = len(docs)
        self.n = n
        self.avg = (sum(self.lens) / n) if n else 1.0
        self.idf = {t: math.log(1 + (n - df[t] + 0.5) / (df[t] + 0.5)) for t in df}

    def _bm25(self, qt, k):
        q_terms = list(dict.fromkeys(qt))
        out = []
        for i, tf in enumerate(self.tfs):
            s = 0.0
            for t in q_terms:
                f = tf.get(t)
                if not f:
                    continue
                denom = f + K1 * (1 - B + B * self.lens[i] / self.avg)
                s += self.idf.get(t, 0.0) * f * (K1 + 1) / denom
            if s > 0:
                out.append((s, i))
        out.sort(key=lambda x: -x[0])
        return out[:k]

    def _tfidf(self, qt, k):
        def vec(counter):
            v = {t: (1 + math.log(f)) * self.idf.get(t, 0.0) for t, f in counter.items()}
            norm = math.sqrt(sum(x * x for x in v.values())) or 1.0
            return {t: x / norm for t, x in v.items()}

        qv = vec(Counter(qt))
        out = []
        for i, tf in enumerate(self.tfs):
            cv = vec(tf)
            s = sum(w * cv.get(t, 0.0) for t, w in qv.items())
            if s > 0:
                out.append((s, i))
        out.sort(key=lambda x: -x[0])
        return out[:k]

    def search(self, query, k=3):
        qt = tokenize(query)
        if not qt:
            return []
        cand = {}
        for fn in (self._bm25, self._tfidf):
            res = fn(qt, 20)
            if not res:
                continue
            top = res[0][0] or 1.0
            for s, i in res:
                slot = cand.setdefault(i, [0.0, 0.0])  # [score, best_raw]
                slot[0] += 0.5 * (s / top)
                slot[1] = max(slot[1], s)
        ranked = sorted(cand.items(), key=lambda kv: (-kv[1][0], -kv[1][1]))
        return [{"doc": self.docs[i], "score": round(v[0], 4)} for i, v in ranked[:k]]
