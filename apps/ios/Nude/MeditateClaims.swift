import Foundation

/// Who you are, from Meditate's ID token. Nude keeps only this, never a token.
struct MeditateIdentity: Equatable {
    let sub: String
    let name: String
    let email: String
    let username: String
}

/// Pure checks on Meditate's answer, kept apart from the sign-in sheet so they can be tested.
enum MeditateClaims {
    static let issuer = "https://paphunkdmywsyxnqviec.supabase.co/auth/v1"
    static let clientId = "499bced3-ac96-435b-b212-8c6f99c281e3"

    enum Failure: Error, Equatable { case malformed, issuer, audience, expired, nonce, subject }

    /// The ID token's claims (its middle part), without checking anything yet.
    static func decode(_ jwt: String) throws -> [String: Any] {
        let parts = jwt.split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count == 3 else { throw Failure.malformed }
        var b = String(parts[1]).replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        while b.count % 4 != 0 { b += "=" }
        guard let data = Data(base64Encoded: b), let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { throw Failure.malformed }
        return obj
    }

    /// Checks issuer, audience, expiry and nonce, then reads who you are.
    /// The token comes straight from Meditate's token endpoint over HTTPS, which OpenID Connect accepts in place of
    /// checking its signature (Core 1.0, section 3.1.3.7).
    static func identity(from claims: [String: Any], nonce: String, now: Date = Date()) throws -> MeditateIdentity {
        guard claims["iss"] as? String == issuer else { throw Failure.issuer }
        let aud: [String] = (claims["aud"] as? [String]) ?? [(claims["aud"] as? String) ?? ""]
        guard aud.contains(clientId) else { throw Failure.audience }
        if aud.count > 1 && claims["azp"] as? String != clientId { throw Failure.audience }
        guard let exp = (claims["exp"] as? NSNumber)?.doubleValue, exp > now.timeIntervalSince1970 - 60 else { throw Failure.expired }
        guard claims["nonce"] as? String == nonce else { throw Failure.nonce }
        guard let sub = claims["sub"] as? String, !sub.isEmpty else { throw Failure.subject }
        let email = (claims["email"] as? String ?? "").lowercased()
        let username = (claims["preferred_username"] as? String).flatMap { $0.isEmpty ? nil : $0 }
            ?? email.split(separator: "@").first.map(String.init) ?? "you"
        let name = (claims["name"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? username
        return MeditateIdentity(sub: sub, name: String(name.prefix(80)), email: email, username: username.lowercased())
    }
}
