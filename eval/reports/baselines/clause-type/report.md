# Clause-type baseline (M-36)

**Synthetic and circular.** Dev-tooling output (ADR-0030, evaluation.md M-36). The clauses were written by a model from a specification and the labels come from that specification, so a high score measures how consistently the generator wrote each type, not how well real contracts are classified. The English text is a translation of the Bangla clause from the same call. Not product accuracy; not legal advice (এটা আইনি পরামর্শ নয়).

## Provenance

- Run: 2026-12-09T14:45:40.659440+00:00 at git 4a16dfe
- Dataset: `export/clauses.csv`, sha256 `cdb3306803632d2e69c1f99700e285b2d9d15c5548547bec844c2406565f1a09`; manifest checked: True; split seed 20261202; split column of the CSV, by pair_id (splits.yaml)
- Python 3.10.14; scikit-learn 1.7.2, numpy 2.2.6, scipy 1.15.3, matplotlib 3.10.7
- Model: TfidfVectorizer(analyzer=char_wb, ngram_range=[2, 5], sublinear_tf=True, min_df=2); LogisticRegression(C chosen on dev from [1.0, 3.0, 10.0, 30.0], max_iter=300)
- Seeds: {"learningCurveSubsampling": [1, 2, 3], "bootstrap": 42, "model": 20261202}; network: blocked (no cloud call, no model call)

| Split | Clauses | Pairs | bn | en |
| --- | ---: | ---: | ---: | ---: |
| train | 8042 | 412 | 4021 | 4021 |
| dev | 1010 | 52 | 505 | 505 |
| test | 992 | 51 | 496 | 496 |

## Hyperparameter (dev only)

| C | train accuracy | dev accuracy |
| ---: | ---: | ---: |
| 1.0 | 0.999 | 0.998 |
| 3.0 (chosen) | 1.000 | 0.999 |
| 10.0 | 1.000 | 0.998 |
| 30.0 | 1.000 | 0.999 |

## Learning curve

Training on a share of the train **pairs**; mean ± sd over 3 subsampling seeds (the 100 % row uses the same data every time). C was chosen on dev, so dev accuracy is slightly optimistic. Figure: `learning_curve.png`.

| Train pairs (share) | Train clauses | Train accuracy | Dev accuracy (of 1010 clauses) |
| --- | ---: | ---: | ---: |
| 42 (10%) | 822 | 1.000 ± 0.000 | 0.998 ± 0.000 |
| 103 (25%) | 2006 | 1.000 ± 0.000 | 0.998 ± 0.001 |
| 206 (50%) | 4000 | 1.000 ± 0.000 | 0.998 ± 0.002 |
| 412 (100%) | 8042 | 1.000 ± 0.000 | 0.999 ± 0.000 |

## Test split (read once)

- Accuracy: 1.000 (992 of 992); 95 % interval 1.000 to 1.000
- Macro F1: 1.000; 95 % interval 1.000 to 1.000
- Macro one-vs-rest AUC: 1.000 over 22 classes; 95 % interval 1.000 to 1.000
- Majority-class reference: 0.036 (36 of 992), class SERVICE_BENEFITS
- Intervals: percentile bootstrap over test pairs, 2000 resamples, seed 42; macro F1 and AUC average the classes present in each resample. Test set: 992 clauses in 51 pairs.
- Controls: exact duplicates of a train text: dev 0 of 1010, test 0 of 992; train labels shuffled, dev accuracy 0.033 (chance 0.045, 22 classes, 1010 clauses)
- **Ceiling.** Every test clause is classified correctly, so the intervals collapse to 1.000 to 1.000 and the ROC curves are at the corner: the test split cannot rank methods. With the controls above (no duplicate texts, chance-level shuffled control), this reads as the generator writing each type with distinctive wording, which is the circularity this report is flagged for.

### Per class

| Class | Precision | Recall | F1 | Support | AUC | AUC 95 % interval |
| --- | ---: | ---: | ---: | ---: | ---: | --- |
| APPOINTMENT_AND_ROLE | 1.000 | 1.000 | 1.000 | 48 | 1.000 | 1.000 to 1.000 |
| CONFIDENTIALITY | 1.000 | 1.000 | 1.000 | 40 | 1.000 | 1.000 to 1.000 |
| DISCIPLINE_AND_MISCONDUCT | 1.000 | 1.000 | 1.000 | 46 | 1.000 | 1.000 to 1.000 |
| DISPUTE_RESOLUTION | 1.000 | 1.000 | 1.000 | 42 | 1.000 | 1.000 to 1.000 |
| GENERAL_PROVISIONS | 1.000 | 1.000 | 1.000 | 42 | 1.000 | 1.000 to 1.000 |
| GOVERNING_LAW | 1.000 | 1.000 | 1.000 | 42 | 1.000 | 1.000 to 1.000 |
| HEALTH_AND_SAFETY | 1.000 | 1.000 | 1.000 | 44 | 1.000 | 1.000 to 1.000 |
| INTELLECTUAL_PROPERTY | 1.000 | 1.000 | 1.000 | 44 | 1.000 | 1.000 to 1.000 |
| LEAVE | 1.000 | 1.000 | 1.000 | 44 | 1.000 | 1.000 to 1.000 |
| MATERNITY_BENEFIT | 1.000 | 1.000 | 1.000 | 48 | 1.000 | 1.000 to 1.000 |
| NON_COMPETE | 1.000 | 1.000 | 1.000 | 40 | 1.000 | 1.000 to 1.000 |
| NOTICE_AND_RESIGNATION | 1.000 | 1.000 | 1.000 | 40 | 1.000 | 1.000 to 1.000 |
| OTHER | 1.000 | 1.000 | 1.000 | 42 | 1.000 | 1.000 to 1.000 |
| OVERTIME | 1.000 | 1.000 | 1.000 | 52 | 1.000 | 1.000 to 1.000 |
| PROBATION | 1.000 | 1.000 | 1.000 | 48 | 1.000 | 1.000 to 1.000 |
| REST_AND_HOLIDAYS | 1.000 | 1.000 | 1.000 | 46 | 1.000 | 1.000 to 1.000 |
| SERVICE_BENEFITS | 1.000 | 1.000 | 1.000 | 36 | 1.000 | 1.000 to 1.000 |
| TERMINATION | 1.000 | 1.000 | 1.000 | 42 | 1.000 | 1.000 to 1.000 |
| TRANSFER_AND_DEPLOYMENT | 1.000 | 1.000 | 1.000 | 36 | 1.000 | 1.000 to 1.000 |
| WAGES | 1.000 | 1.000 | 1.000 | 58 | 1.000 | 1.000 to 1.000 |
| WAGE_PAYMENT_AND_DEDUCTIONS | 1.000 | 1.000 | 1.000 | 58 | 1.000 | 1.000 to 1.000 |
| WORKING_HOURS | 1.000 | 1.000 | 1.000 | 54 | 1.000 | 1.000 to 1.000 |

### By language and by planted risk

| Group | Clauses | Correct | Accuracy | Macro F1 |
| --- | ---: | ---: | ---: | ---: |
| language bn | 496 | 496 | 1.000 | 1.000 |
| language en | 496 | 496 | 1.000 | 1.000 |
| planted risk true | 296 | 296 | 1.000 | 1.000 |
| planted risk false | 696 | 696 | 1.000 | 1.000 |

### Most frequent confusions

| True | Predicted | Clauses |
| --- | --- | ---: |
| none | | |

Figures: `roc_ovr.png`, `confusion_matrix.png` (counts in `confusion_matrix.csv`).

## Limitations

- Circular: labels come from the generation spec and the same model wrote the text.
- Bangla and English clauses of one pair are near-translations; pair-level splits and a pair-level bootstrap keep them together, but they are not independent evidence.
- Not comparable with M-30 or M-33 (different data) and not product accuracy.

Synthetic and circular.
