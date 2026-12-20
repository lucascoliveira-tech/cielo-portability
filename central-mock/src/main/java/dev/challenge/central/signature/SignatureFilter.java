package dev.challenge.central.signature;

import static java.nio.charset.StandardCharsets.UTF_8;

import dev.challenge.central.CentralProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

/** Verifies the X-Signature of every Central request and signs every Central response. Actuator is excluded. */
@Component
class SignatureFilter extends OncePerRequestFilter {

    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    private static final byte[] INVALID_SIGNATURE_BODY = """
            {"type":"about:blank","title":"Unauthorized","status":401,"detail":"Missing or invalid X-Signature."}"""
            .getBytes(UTF_8);

    private final HmacSigner signer;

    SignatureFilter(CentralProperties properties) {
        this.signer = new HmacSigner(properties.hmacSecret());
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().startsWith("/actuator");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        byte[] body = request.getInputStream().readAllBytes();
        byte[] message = HmacSigner.requestMessage(
                request.getMethod(), request.getRequestURI(), request.getHeader(IDEMPOTENCY_KEY), body);

        ContentCachingResponseWrapper signedResponse = new ContentCachingResponseWrapper(response);
        if (signer.verify(message, request.getHeader(HmacSigner.HEADER))) {
            chain.doFilter(new CachedBodyRequest(request, body), signedResponse);
        } else {
            signedResponse.setStatus(HttpStatus.UNAUTHORIZED.value());
            signedResponse.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            signedResponse.getOutputStream().write(INVALID_SIGNATURE_BODY);
        }
        byte[] responseBody = signedResponse.getContentAsByteArray();
        signedResponse.setHeader(HmacSigner.HEADER,
                signer.sign(HmacSigner.responseMessage(signedResponse.getStatus(), responseBody)));
        signedResponse.copyBodyToResponse();
    }

    /** Replays the body already read for signature verification. */
    private static final class CachedBodyRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream input = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return input.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public int read() {
                    return input.read();
                }

                @Override
                public int read(byte[] buffer, int offset, int length) {
                    return input.read(buffer, offset, length);
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), UTF_8));
        }
    }
}
