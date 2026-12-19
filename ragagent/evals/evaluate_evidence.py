"""Compare fixed, keyword and vector retrieval on annotated passages in the same index."""
from __future__ import annotations

import argparse
import asyncio
import hashlib
import json
import math
import os
import re
import unicodedata
from collections import Counter
from dataclasses import dataclass
from pathlib import Path

from ragagent.agent.tools.knowledge import KnowledgeSearchTool, evidence_chunk_id

CASES = Path(__file__).with_name("evidence_cases.json")


@dataclass(frozen=True)
class Passage:
    chunk_id: str
    source: str
    content: str


def normalized(text: str) -> str:
    return "".join(unicodedata.normalize("NFKC", text).casefold().split())


def tokens(text: str) -> set[str]:
    parts = re.findall(r"[\u3400-\u9fff]+|[a-z0-9]+", unicodedata.normalize("NFKC", text).casefold())
    terms = set()
    for part in parts:
        if len(part) > 1 and "\u3400" <= part[0] <= "\u9fff":
            terms.update(part[index:index + 2] for index in range(len(part) - 1))
        else:
            terms.add(part)
    return terms


class KeywordSearch:
    def __init__(self, passages: list[Passage]):
        self.documents = [(passage.chunk_id, tokens(passage.content)) for passage in passages]
        counts = Counter(term for _, terms in self.documents for term in terms)
        self.weights = {term: math.log1p(len(passages) / frequency) for term, frequency in counts.items()}

    def search(self, question: str, limit: int) -> list[str]:
        query = tokens(question)
        scores = [(sum(self.weights[term] for term in sorted(query & terms)), identifier)
                  for identifier, terms in self.documents]
        return [identifier for score, identifier in sorted(scores, key=lambda pair: (-pair[0], pair[1])) if score > 0][:limit]


def gold_chunks(case: dict, passages: list[Passage]) -> set[str]:
    expected = set()
    for annotation in case.get("evidence", []):
        anchor = normalized(annotation["anchor"])
        matches = {passage.chunk_id for passage in passages
                   if passage.source == annotation["source"] and anchor in normalized(passage.content)}
        if not matches:
            raise ValueError(f"Case {case['id']} has no indexed match for its annotated passage")
        expected.update(matches)
    if case["expected_action"] == "answer" and not expected:
        raise ValueError(f"Case {case['id']} needs at least one evidence passage")
    return expected


def rank_of_evidence(ranked: list[str], expected: set[str]) -> int | None:
    return next((rank for rank, identifier in enumerate(ranked, 1) if identifier in expected), None)


def statistics(rows: list[dict], method: str) -> dict:
    answerable = [row for row in rows if row["expectedAction"] == "answer"]
    if not answerable:
        raise ValueError("At least one answerable case is required")
    positions = [row["firstRelevantRank"][method] for row in answerable]
    hits = sum(rank is not None for rank in positions)
    return {
        "hits": hits,
        "answerableCases": len(positions),
        "hitAt5": round(hits / len(positions), 4),
        "mrrAt5": round(sum(1 / rank for rank in positions if rank is not None) / len(positions), 4),
    }


async def evaluate() -> dict:
    from chromadb import PersistentClient
    from chromadb.config import Settings
    from langchain_chroma import Chroma

    from ragagent.model.factory import embed_model
    from ragagent.settings import Settings as AgentSettings
    from ragagent.utils.config_handler import chroma_conf, rag_conf

    path = Path(chroma_conf["persist_directory"])
    if not (path / "chroma.sqlite3").is_file():
        raise FileNotFoundError("Run from the repository root with an existing Chroma index")
    client = PersistentClient(path=str(path), settings=Settings(anonymized_telemetry=False))
    store = Chroma(client=client, collection_name=chroma_conf["collection_name"],
                   embedding_function=embed_model, create_collection_if_not_exists=False)
    indexed = store.get(include=["documents", "metadatas"])
    passages = []
    for content, metadata in zip(indexed["documents"], indexed["metadatas"], strict=True):
        if content:
            source = str((metadata or {}).get("source", "unknown")).replace("\\", "/").split("/")[-1]
            passages.append(Passage(evidence_chunk_id(content), source, content))
    by_id = {p.chunk_id: p for p in passages}
    unique = list(by_id.values())
    fingerprint = hashlib.sha256("\n".join(sorted(f"{p.source}:{p.chunk_id}" for p in passages)).encode("utf-8")).hexdigest()

    cases = json.loads(CASES.read_text(encoding="utf-8"))
    annotations = {case["id"]: gold_chunks(case, passages) for case in cases}
    keyword = KeywordSearch(unique)
    fixed = sorted(by_id)[:5]
    vector = KnowledgeSearchTool(store)
    threshold = AgentSettings.from_env().rag_confidence_threshold
    rows = []
    for case in cases:
        matched = await vector.search(case["question"], top_k=5)
        ranked = {
            "fixed": fixed,
            "keyword": keyword.search(case["question"], 5),
            "vector": [row["chunkId"] for row in matched],
        }
        expected = annotations[case["id"]]
        score = max((row["score"] for row in matched), default=0.0)
        rows.append({
            "id": case["id"],
            "question": case["question"],
            "expectedAction": case["expected_action"],
            "reason": case.get("reason"),
            "expectedChunkIds": sorted(expected),
            "firstRelevantRank": {name: rank_of_evidence(result, expected) for name, result in ranked.items()},
            "rankedChunkIds": ranked,
            "vectorBestScore": score,
            "vectorTopSource": matched[0]["source"] if matched else None,
            "vectorAboveThreshold": score >= threshold,
        })
    held = [row for row in rows if row["expectedAction"] != "answer"]
    return {
        "caseCount": len(rows),
        "corpusPassages": len(passages),
        "uniqueChunkIds": len(unique),
        "corpusFingerprint": fingerprint,
        "embeddingModel": rag_conf["embedding_model_name"],
        "threshold": threshold,
        "methods": {method: statistics(rows, method) for method in ("fixed", "keyword", "vector")},
        "nonAnswerCases": len(held),
        "nonAnswerAboveThreshold": sum(row["vectorAboveThreshold"] for row in held),
        "rows": rows,
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    os.environ.setdefault("ANONYMIZED_TELEMETRY", "False")
    result = asyncio.run(evaluate())
    rendered = json.dumps(result, ensure_ascii=False, indent=2)
    if args.output:
        args.output.write_text(rendered + "\n", encoding="utf-8")
        print(json.dumps({key: value for key, value in result.items() if key != "rows"},
                         ensure_ascii=False, indent=2))
    else:
        print(rendered)


if __name__ == "__main__":
    main()
