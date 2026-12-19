from ragagent.evals.evaluate_evidence import KeywordSearch, Passage, gold_chunks, rank_of_evidence, statistics


def test_same_file_with_unrelated_passage_gets_no_credit():
    passages = [
        Passage("unrelated", "故障排除.txt", "水箱漏水时检查密封圈。"),
        Passage("gold", "故障排除.txt", "清理充电座红外接收区。"),
    ]
    case = {"id": "dock", "expected_action": "answer",
            "evidence": [{"source": "故障排除.txt", "anchor": "充电座红外接收区"}]}

    gold = gold_chunks(case, passages)
    assert gold == {"gold"}
    assert rank_of_evidence(["unrelated"], gold) is None
    assert rank_of_evidence(KeywordSearch(passages).search("充电座红外接收区被挡住", 5), gold) == 1
    report = statistics([
        {"expectedAction": "answer", "firstRelevantRank": {"vector": 2}},
        {"expectedAction": "clarify", "firstRelevantRank": {"vector": None}},
    ], "vector")
    assert report == {"hits": 1, "answerableCases": 1, "hitAt5": 1.0, "mrrAt5": 0.5}
