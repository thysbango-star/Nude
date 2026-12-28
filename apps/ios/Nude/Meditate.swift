import Foundation
import AuthenticationServices
import CryptoKit
import UIKit

/// Continue with Meditate on iPhone and iPad.
///
/// OAuth 2.1 code flow with PKCE (S256), shown in Apple's secure sign-in sheet (ASWebAuthenticationSession), where
/// Google lets you sign in (it refuses inside an app's own web view). Meditate offers Google, Lovable or email.
/// The code is exchanged here, the ID token is checked, and then every token is dropped.
@MainActor
final class MeditateSignIn: NSObject, ASWebAuthenticationPresentationContextProviding {
    struct Problem: LocalizedError { let message: String; var errorDescription: String? { message } }
    private var session: ASWebAuthenticationSession?

    nonisolated func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        MainActor.assumeIsolated {
            UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap(\.windows).first { $0.isKeyWindow } ?? ASPresentationAnchor()
        }
    }

    func signIn() async throws -> MeditateIdentity {
        let disco = try await discovery()
        let verifier = Self.random(32), state = Self.random(16), nonce = Self.random(16)
        let challenge = Self.b64url(Data(SHA256.hash(data: Data(verifier.utf8))))
        guard var c = URLComponents(string: disco.authorize) else { throw Problem(message: "Meditate isn't reachable right now.") }
        c.queryItems = [
            .init(name: "response_type", value: "code"), .init(name: "client_id", value: MeditateClaims.clientId),
            .init(name: "redirect_uri", value: "nude://auth/callback"), .init(name: "scope", value: "openid email profile"),
            .init(name: "state", value: state), .init(name: "nonce", value: nonce),
            .init(name: "code_challenge", value: challenge), .init(name: "code_challenge_method", value: "S256"),
        ]
        guard let url = c.url else { throw Problem(message: "Meditate isn't reachable right now.") }
        let callback: URL = try await withCheckedThrowingContinuation { cont in
            let s = ASWebAuthenticationSession(url: url, callbackURLScheme: "nude") { back, error in
                if let back { cont.resume(returning: back); return }
                if (error as? ASWebAuthenticationSessionError)?.code == .canceledLogin { cont.resume(throwing: Problem(message: "Sign-in was cancelled.")) }
                else { cont.resume(throwing: Problem(message: "Meditate didn't finish signing you in. Try again.")) }
            }
            s.presentationContextProvider = self
            s.prefersEphemeralWebBrowserSession = false
            session = s
            if !s.start() { cont.resume(throwing: Problem(message: "The sign-in sheet didn't open. Try again.")) }
        }
        session = nil
        let items = URLComponents(url: callback, resolvingAgainstBaseURL: false)?.queryItems ?? []
        func q(_ n: String) -> String? { items.first { $0.name == n }?.value }
        if q("error") != nil { throw Problem(message: q("error_description") ?? "Meditate didn't sign you in.") }
        guard q("state") == state, let code = q("code") else { throw Problem(message: "That sign-in didn't match this one. Try again.") }

        guard let tokenURL = URL(string: disco.token) else { throw Problem(message: "Meditate isn't reachable right now.") }
        var req = URLRequest(url: tokenURL)
        req.httpMethod = "POST"
        req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        let form = ["grant_type": "authorization_code", "code": code, "redirect_uri": "nude://auth/callback",
                    "client_id": MeditateClaims.clientId, "code_verifier": verifier]
        req.httpBody = form.map { "\($0.key)=\(Self.formEncode($0.value))" }.joined(separator: "&").data(using: .utf8)
        let (data, resp) = try await URLSession.shared.data(for: req)
        guard (resp as? HTTPURLResponse)?.statusCode == 200,
              let j = try? JSONSerialization.jsonObject(with: data) as? [String: Any], let idToken = j["id_token"] as? String
        else { throw Problem(message: "Meditate didn't confirm the sign-in. Try again.") }
        do { return try MeditateClaims.identity(from: MeditateClaims.decode(idToken), nonce: nonce) }
        catch { throw Problem(message: "Nude couldn't check Meditate's answer, so it didn't sign you in.") }
    }

    private struct Discovery { let authorize: String; let token: String }

    private func discovery() async throws -> Discovery {
        guard let url = URL(string: MeditateClaims.issuer + "/.well-known/openid-configuration") else { throw Problem(message: "Meditate isn't reachable right now.") }
        let (data, _) = try await URLSession.shared.data(from: url)
        guard let j = try? JSONSerialization.jsonObject(with: data) as? [String: Any], j["issuer"] as? String == MeditateClaims.issuer,
              let a = j["authorization_endpoint"] as? String, a.hasPrefix("https://"),
              let t = j["token_endpoint"] as? String, t.hasPrefix("https://")
        else { throw Problem(message: "Meditate isn't reachable right now.") }
        return Discovery(authorize: a, token: t)
    }

    private static func random(_ n: Int) -> String {
        var b = [UInt8](repeating: 0, count: n)
        _ = SecRandomCopyBytes(kSecRandomDefault, n, &b)
        return b64url(Data(b))
    }
    private static func b64url(_ d: Data) -> String {
        d.base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
    }
    private static func formEncode(_ s: String) -> String {
        var allowed = CharacterSet.alphanumerics; allowed.insert(charactersIn: "-._~")
        return s.addingPercentEncoding(withAllowedCharacters: allowed) ?? s
    }
}
