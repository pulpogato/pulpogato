abstract sig BoolValue {}
one sig Yes, No extends BoolValue {}

abstract sig Score {}
one sig Zero, One, Two extends Score {}

abstract sig Choice {}
one sig FirstChoice, SecondChoice, WildcardChoice, NoChoice extends Choice {}

sig DecisionCase {
    firstStrict: one BoolValue,
    secondStrict: one BoolValue,
    firstFallback: one BoolValue,
    secondFallback: one BoolValue,
    wildcardAvailable: one BoolValue,
    firstScore: one Score,
    secondScore: one Score,
    strictChoice: one Choice,
    strictAmbiguous: one BoolValue,
    lenientChoice: one Choice
}

one sig StrictBothSuccess, StrictSecondOnly, StrictWildcardOnly, StrictNoMatch,
        LenientHigherScore, LenientTieBreak, LenientUnknownKeyFallback,
        LenientFallbackIneligible, LenientSpecificBeforeWildcard extends DecisionCase {}

pred higher[left, right: Score] {
    (left = One and right = Zero) or
    (left = Two and right in Zero + One)
}

pred firstEligible[c: DecisionCase] {
    c.firstStrict = Yes or c.firstFallback = Yes
}

pred secondEligible[c: DecisionCase] {
    c.secondStrict = Yes or c.secondFallback = Yes
}

pred firstPreferred[c: DecisionCase] {
    firstEligible[c] and
    (not secondEligible[c] or c.firstScore = c.secondScore or higher[c.firstScore, c.secondScore])
}

pred secondPreferred[c: DecisionCase] {
    secondEligible[c] and
    (not firstEligible[c] or higher[c.secondScore, c.firstScore])
}

fact DecisionFixtures {
    StrictBothSuccess.firstStrict = Yes
    StrictBothSuccess.secondStrict = Yes
    StrictBothSuccess.firstFallback = No
    StrictBothSuccess.secondFallback = No
    StrictBothSuccess.wildcardAvailable = Yes
    StrictBothSuccess.firstScore = Zero
    StrictBothSuccess.secondScore = Zero

    StrictSecondOnly.firstStrict = No
    StrictSecondOnly.secondStrict = Yes
    StrictSecondOnly.firstFallback = No
    StrictSecondOnly.secondFallback = No
    StrictSecondOnly.wildcardAvailable = Yes
    StrictSecondOnly.firstScore = Zero
    StrictSecondOnly.secondScore = Zero

    StrictWildcardOnly.firstStrict = No
    StrictWildcardOnly.secondStrict = No
    StrictWildcardOnly.firstFallback = No
    StrictWildcardOnly.secondFallback = No
    StrictWildcardOnly.wildcardAvailable = Yes
    StrictWildcardOnly.firstScore = Zero
    StrictWildcardOnly.secondScore = Zero

    StrictNoMatch.firstStrict = No
    StrictNoMatch.secondStrict = No
    StrictNoMatch.firstFallback = No
    StrictNoMatch.secondFallback = No
    StrictNoMatch.wildcardAvailable = No
    StrictNoMatch.firstScore = Zero
    StrictNoMatch.secondScore = Zero

    LenientHigherScore.firstStrict = No
    LenientHigherScore.secondStrict = No
    LenientHigherScore.firstFallback = Yes
    LenientHigherScore.secondFallback = Yes
    LenientHigherScore.wildcardAvailable = No
    LenientHigherScore.firstScore = One
    LenientHigherScore.secondScore = Two

    LenientTieBreak.firstStrict = No
    LenientTieBreak.secondStrict = No
    LenientTieBreak.firstFallback = Yes
    LenientTieBreak.secondFallback = Yes
    LenientTieBreak.wildcardAvailable = No
    LenientTieBreak.firstScore = One
    LenientTieBreak.secondScore = One

    LenientUnknownKeyFallback.firstStrict = No
    LenientUnknownKeyFallback.secondStrict = No
    LenientUnknownKeyFallback.firstFallback = Yes
    LenientUnknownKeyFallback.secondFallback = No
    LenientUnknownKeyFallback.wildcardAvailable = Yes
    LenientUnknownKeyFallback.firstScore = One
    LenientUnknownKeyFallback.secondScore = Zero

    LenientFallbackIneligible.firstStrict = No
    LenientFallbackIneligible.secondStrict = No
    LenientFallbackIneligible.firstFallback = No
    LenientFallbackIneligible.secondFallback = No
    LenientFallbackIneligible.wildcardAvailable = Yes
    LenientFallbackIneligible.firstScore = Zero
    LenientFallbackIneligible.secondScore = Zero

    LenientSpecificBeforeWildcard.firstStrict = Yes
    LenientSpecificBeforeWildcard.secondStrict = Yes
    LenientSpecificBeforeWildcard.firstFallback = No
    LenientSpecificBeforeWildcard.secondFallback = No
    LenientSpecificBeforeWildcard.wildcardAvailable = Yes
    LenientSpecificBeforeWildcard.firstScore = Zero
    LenientSpecificBeforeWildcard.secondScore = Zero

}

fact SelectionSemantics {
    all c: DecisionCase |
        (c.strictChoice = FirstChoice iff c.firstStrict = Yes) and
        (c.strictChoice = SecondChoice iff c.firstStrict = No and c.secondStrict = Yes) and
        (c.strictChoice = WildcardChoice iff
            c.firstStrict = No and c.secondStrict = No and c.wildcardAvailable = Yes) and
        (c.strictChoice = NoChoice iff
            c.firstStrict = No and c.secondStrict = No and c.wildcardAvailable = No) and
        (c.strictAmbiguous = Yes iff c.firstStrict = Yes and c.secondStrict = Yes) and
        (c.strictAmbiguous = No iff not (c.firstStrict = Yes and c.secondStrict = Yes)) and
        (c.lenientChoice = FirstChoice iff firstPreferred[c]) and
        (c.lenientChoice = SecondChoice iff secondPreferred[c]) and
        (c.lenientChoice = WildcardChoice iff
            not firstEligible[c] and not secondEligible[c] and c.wildcardAvailable = Yes) and
        (c.lenientChoice = NoChoice iff
            not firstEligible[c] and not secondEligible[c] and c.wildcardAvailable = No)
}

assert StrictSelectionUsesFirstSuccessfulBranch {
    all c: DecisionCase | c.firstStrict = Yes implies c.strictChoice = FirstChoice
}

assert LenientUsesHighestScoreAndStableTieBreak {
    all c: DecisionCase |
        firstPreferred[c] implies c.lenientChoice = FirstChoice
}

assert WildcardIsOnlyAFallback {
    all c: DecisionCase |
        c.lenientChoice = WildcardChoice implies
            not firstEligible[c] and not secondEligible[c] and c.wildcardAvailable = Yes
}

pred Export {}

run Export for 9 expect 1
check StrictSelectionUsesFirstSuccessfulBranch for 9 expect 0
check LenientUsesHighestScoreAndStableTieBreak for 9 expect 0
check WildcardIsOnlyAFallback for 9 expect 0
