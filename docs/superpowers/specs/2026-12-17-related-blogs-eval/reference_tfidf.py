"""Reference scorer behind the 2026-12-17 test. Needs scikit-learn.

Input: a JSON list of {"title", "tags", "text"}; output: the cosine matrix.
The Java scorer must reproduce these numbers (see the spec, "The scorer").
"""
import json
import sys

from sklearn.feature_extraction.text import TfidfVectorizer


def document(post):
    return " ".join([post["title"]] * 3 + list(map(str, post["tags"])) * 2 + [post["text"]])


def similarities(posts):
    vectors = TfidfVectorizer(sublinear_tf=True, stop_words="english", min_df=2,
                              max_df=0.5, ngram_range=(1, 2)).fit_transform(map(document, posts))
    return (vectors @ vectors.T).toarray()


if __name__ == "__main__":
    with open(sys.argv[1], encoding="utf-8") as handle:
        json.dump(similarities(json.load(handle)).round(6).tolist(), sys.stdout)
