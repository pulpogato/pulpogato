abstract sig Method {}
one sig Get, Post extends Method {}

abstract sig Scheme {}
one sig Http, Https extends Scheme {}

abstract sig Host {}
one sig ApiHost, OtherHost extends Host {}

abstract sig Port {}
one sig DefaultPort, ExplicitPort extends Port {}

abstract sig Path {}
one sig ResourcePath, OtherPath extends Path {}

abstract sig Query {}
one sig NoQuery, WithQuery extends Query {}

abstract sig Accept {}
one sig DefaultAccept, OtherAccept extends Accept {}

abstract sig ContentType {}
one sig NoContentType, JsonContentType extends ContentType {}

abstract sig Subject {}
one sig NoSubject, UserA, UserB extends Subject {}

abstract sig CredentialFingerprint {}
one sig NoFingerprint, FingerprintA, FingerprintB, FingerprintC,
        FingerprintAB, FingerprintBA extends CredentialFingerprint {}

abstract sig AuthorizationValues {}
one sig NoAuthorization, BearerA, BearerB, BearerC,
        MultipleAB, MultipleBA extends AuthorizationValues {}

abstract sig RepresentationVersion {}
one sig Version3 extends RepresentationVersion {}

sig CacheKeyData {
    representationVersion: one RepresentationVersion,
    scheme: one Scheme,
    method: one Method,
    host: one Host,
    port: one Port,
    path: one Path,
    query: one Query,
    accept: one Accept,
    contentType: one ContentType,
    jwtSubject: one Subject,
    credentialFingerprint: one CredentialFingerprint
}

abstract sig RequestCase {
    method: one Method,
    scheme: one Scheme,
    host: one Host,
    port: one Port,
    path: one Path,
    query: one Query,
    accept: one Accept,
    contentType: one ContentType,
    jwtSubject: one Subject,
    credentialFingerprint: one CredentialFingerprint,
    authorizationValues: one AuthorizationValues,
    cacheKeyData: one CacheKeyData
}

one sig Baseline, DifferentMethod, DifferentHost, DifferentPort, DifferentPath,
        DifferentQuery, DifferentAccept, DifferentContentType, DifferentScheme, AuthenticatedA,
        SameSubjectDifferentCredential, DifferentSubject, MultipleAuthorizationAB,
        MultipleAuthorizationBA extends RequestCase {}

fact RequestFixtures {
    all case: RequestCase |
        (case = DifferentMethod implies case.method = Post) and
        (case != DifferentMethod implies case.method = Get) and
        (case = DifferentScheme implies case.scheme = Http) and
        (case != DifferentScheme implies case.scheme = Https) and
        (case = DifferentHost implies case.host = OtherHost) and
        (case != DifferentHost implies case.host = ApiHost) and
        (case = DifferentPort implies case.port = ExplicitPort) and
        (case != DifferentPort implies case.port = DefaultPort) and
        (case = DifferentPath implies case.path = OtherPath) and
        (case != DifferentPath implies case.path = ResourcePath) and
        (case = DifferentQuery implies case.query = WithQuery) and
        (case != DifferentQuery implies case.query = NoQuery) and
        (case = DifferentAccept implies case.accept = OtherAccept) and
        (case != DifferentAccept implies case.accept = DefaultAccept) and
        (case = DifferentContentType implies case.contentType = JsonContentType) and
        (case != DifferentContentType implies case.contentType = NoContentType) and
        (case = AuthenticatedA implies
            case.jwtSubject = UserA and
            case.credentialFingerprint = FingerprintA and
            case.authorizationValues = BearerA) and
        (case = SameSubjectDifferentCredential implies
            case.jwtSubject = UserA and
            case.credentialFingerprint = FingerprintB and
            case.authorizationValues = BearerB) and
        (case = DifferentSubject implies
            case.jwtSubject = UserB and
            case.credentialFingerprint = FingerprintC and
            case.authorizationValues = BearerC) and
        (case = MultipleAuthorizationAB implies
            case.jwtSubject = UserA and
            case.credentialFingerprint = FingerprintAB and
            case.authorizationValues = MultipleAB) and
        (case = MultipleAuthorizationBA implies
            case.jwtSubject = UserA and
            case.credentialFingerprint = FingerprintBA and
            case.authorizationValues = MultipleBA) and
        (case in Baseline + DifferentMethod + DifferentHost + DifferentPort +
            DifferentPath + DifferentQuery + DifferentAccept + DifferentContentType + DifferentScheme
            implies
            case.jwtSubject = NoSubject and
            case.credentialFingerprint = NoFingerprint and
            case.authorizationValues = NoAuthorization)
}

fact CacheKeyDataConstruction {
    all case: RequestCase |
        case.cacheKeyData.representationVersion = Version3 and
        case.cacheKeyData.scheme = case.scheme and
        case.cacheKeyData.method = case.method and
        case.cacheKeyData.host = case.host and
        case.cacheKeyData.port = case.port and
        case.cacheKeyData.path = case.path and
        case.cacheKeyData.query = case.query and
        case.cacheKeyData.accept = case.accept and
        case.cacheKeyData.contentType = case.contentType and
        case.cacheKeyData.jwtSubject = case.jwtSubject and
        case.cacheKeyData.credentialFingerprint = case.credentialFingerprint
}

pred allowedShare[left, right: RequestCase] {
    left.method = right.method
    left.scheme = right.scheme
    left.host = right.host
    left.port = right.port
    left.path = right.path
    left.query = right.query
    left.accept = right.accept
    left.contentType = right.contentType
    left.jwtSubject = right.jwtSubject
    left.credentialFingerprint = right.credentialFingerprint
}

pred sameKey[left, right: RequestCase] {
    left.cacheKeyData.representationVersion = right.cacheKeyData.representationVersion
    left.cacheKeyData.scheme = right.cacheKeyData.scheme
    left.cacheKeyData.method = right.cacheKeyData.method
    left.cacheKeyData.host = right.cacheKeyData.host
    left.cacheKeyData.port = right.cacheKeyData.port
    left.cacheKeyData.path = right.cacheKeyData.path
    left.cacheKeyData.query = right.cacheKeyData.query
    left.cacheKeyData.accept = right.cacheKeyData.accept
    left.cacheKeyData.contentType = right.cacheKeyData.contentType
    left.cacheKeyData.jwtSubject = right.cacheKeyData.jwtSubject
    left.cacheKeyData.credentialFingerprint = right.cacheKeyData.credentialFingerprint
}

assert KeyInputsMatchSharePolicy {
    all left, right: RequestCase | sameKey[left, right] iff allowedShare[left, right]
}

assert DifferentCredentialListsHaveDifferentOpaqueFingerprints {
    all left, right: RequestCase |
        left.jwtSubject = right.jwtSubject and
        left.authorizationValues != right.authorizationValues
        implies left.credentialFingerprint != right.credentialFingerprint
}

pred Export {}

run Export for 14 expect 1
check KeyInputsMatchSharePolicy for 14 expect 0
check DifferentCredentialListsHaveDifferentOpaqueFingerprints for 14 expect 0
