//! Minimal RFC 6455 WebSocket server framing and HTTP Upgrade handshake.
//!
//! Designed to run behind a standard TLS terminator (Caddy, Nginx, reverse proxy)
//! for `wss://` in production or directly on a LAN (`ws://`) for local testing.
//! Enforces strict frame and header size bounds to prevent memory exhaustion.

use std::io::{self, Read, Write};
use std::net::TcpStream;

use base64::Engine;

const WS_GUID: &str = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
const MAX_HTTP_HEADER_LINES: usize = 64;
const MAX_HTTP_LINE_BYTES: usize = 2048;

pub const OP_BINARY: u8 = 0x2;
pub const OP_CLOSE: u8 = 0x8;
pub const OP_PING: u8 = 0x9;
pub const OP_PONG: u8 = 0xA;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum WsFrame {
    Binary(Vec<u8>),
    Ping(Vec<u8>),
    Pong(Vec<u8>),
    Close,
}

#[derive(Debug)]
pub enum HandshakeOutcome {
    WebSocket,
    HealthCheck,
}

/// Performs the HTTP/1.1 -> WebSocket (RFC 6455) Upgrade handshake,
/// or serves `GET /health` with `200 OK` for reverse-proxy health checks.
pub fn server_handshake(stream: &mut TcpStream) -> io::Result<HandshakeOutcome> {
    let mut request_line = String::new();
    let n = read_header_line(stream, &mut request_line, MAX_HTTP_LINE_BYTES)?;
    if n == 0 {
        return Err(io::Error::new(io::ErrorKind::UnexpectedEof, "empty request"));
    }

    let parts: Vec<&str> = request_line.split_whitespace().collect();
    if parts.len() < 2 || parts[0] != "GET" {
        let _ = stream.write_all(b"HTTP/1.1 405 Method Not Allowed\r\nConnection: close\r\n\r\n");
        return Err(io::Error::new(io::ErrorKind::InvalidData, "method not allowed"));
    }
    let path = parts[1];

    let mut ws_key: Option<String> = None;
    let mut is_upgrade = false;
    for _ in 0..MAX_HTTP_HEADER_LINES {
        let mut line = String::new();
        let bytes = read_header_line(stream, &mut line, MAX_HTTP_LINE_BYTES)?;
        if bytes == 0 || line == "\r\n" || line == "\n" {
            break;
        }
        if let Some((name, value)) = line.split_once(':') {
            let name_lower = name.trim().to_ascii_lowercase();
            let val = value.trim();
            if name_lower == "sec-websocket-key" {
                ws_key = Some(val.to_string());
            } else if name_lower == "upgrade" && val.eq_ignore_ascii_case("websocket") {
                is_upgrade = true;
            }
        }
    }

    if path == "/health" && !is_upgrade {
        let body = b"ok\n";
        let resp = format!(
            "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
            body.len()
        );
        stream.write_all(resp.as_bytes())?;
        stream.write_all(body)?;
        stream.flush()?;
        return Ok(HandshakeOutcome::HealthCheck);
    }

    let Some(key) = ws_key.filter(|k| is_upgrade && !k.is_empty() && k.len() <= 64) else {
        let _ = stream.write_all(
            b"HTTP/1.1 426 Upgrade Required\r\nUpgrade: websocket\r\nConnection: close\r\n\r\n",
        );
        return Err(io::Error::new(
            io::ErrorKind::InvalidData,
            "missing websocket upgrade headers",
        ));
    };

    let accept = compute_accept_key(&key);
    let resp = format!(
        "HTTP/1.1 101 Switching Protocols\r\n\
         Upgrade: websocket\r\n\
         Connection: Upgrade\r\n\
         Sec-WebSocket-Accept: {accept}\r\n\r\n"
    );
    stream.write_all(resp.as_bytes())?;
    stream.flush()?;
    Ok(HandshakeOutcome::WebSocket)
}

fn read_header_line(reader: &mut impl Read, buf: &mut String, max_bytes: usize) -> io::Result<usize> {
    let mut raw = Vec::new();
    let mut byte = [0u8; 1];
    loop {
        match reader.read(&mut byte)? {
            0 => break,
            _ => {
                raw.push(byte[0]);
                if raw.len() > max_bytes {
                    return Err(io::Error::new(io::ErrorKind::InvalidData, "header line too long"));
                }
                if byte[0] == b'\n' {
                    break;
                }
            }
        }
    }
    let s = std::str::from_utf8(&raw)
        .map_err(|_| io::Error::new(io::ErrorKind::InvalidData, "invalid utf8 header"))?;
    buf.push_str(s);
    Ok(raw.len())
}

/// Reads a single masked client -> server WebSocket frame (RFC 6455).
/// Rejects unmasked client frames and frames exceeding `max_payload`.
pub fn read_client_frame(reader: &mut impl Read, max_payload: usize) -> io::Result<WsFrame> {
    let mut hdr = [0u8; 2];
    reader.read_exact(&mut hdr)?;
    let fin = (hdr[0] & 0x80) != 0;
    let opcode = hdr[0] & 0x0F;
    let masked = (hdr[1] & 0x80) != 0;
    let len7 = (hdr[1] & 0x7F) as u64;

    if !fin || !masked {
        return Err(io::Error::new(
            io::ErrorKind::InvalidData,
            "fragmented or unmasked client frame",
        ));
    }

    let payload_len: usize = match len7 {
        0..=125 => len7 as usize,
        126 => {
            let mut ext = [0u8; 2];
            reader.read_exact(&mut ext)?;
            u16::from_be_bytes(ext) as usize
        }
        127 => {
            let mut ext = [0u8; 8];
            reader.read_exact(&mut ext)?;
            let l = u64::from_be_bytes(ext);
            usize::try_from(l)
                .map_err(|_| io::Error::new(io::ErrorKind::InvalidData, "frame too large"))?
        }
        _ => unreachable!(),
    };

    if payload_len > max_payload {
        return Err(io::Error::new(
            io::ErrorKind::InvalidData,
            "frame payload exceeds limit",
        ));
    }

    let mut mask = [0u8; 4];
    reader.read_exact(&mut mask)?;

    let mut payload = vec![0u8; payload_len];
    if payload_len > 0 {
        reader.read_exact(&mut payload)?;
        for (i, b) in payload.iter_mut().enumerate() {
            *b ^= mask[i & 3];
        }
    }

    match opcode {
        OP_BINARY => Ok(WsFrame::Binary(payload)),
        OP_PING => Ok(WsFrame::Ping(payload)),
        OP_PONG => Ok(WsFrame::Pong(payload)),
        OP_CLOSE => Ok(WsFrame::Close),
        _ => Err(io::Error::new(
            io::ErrorKind::InvalidData,
            "unsupported websocket opcode",
        )),
    }
}

/// Writes an unmasked server -> client WebSocket frame (RFC 6455).
pub fn write_server_frame(writer: &mut impl Write, opcode: u8, payload: &[u8]) -> io::Result<()> {
    let mut header = Vec::with_capacity(10);
    header.push(0x80 | (opcode & 0x0F));
    let len = payload.len();
    if len <= 125 {
        header.push(len as u8);
    } else if len <= u16::MAX as usize {
        header.push(126);
        header.extend_from_slice(&(len as u16).to_be_bytes());
    } else {
        header.push(127);
        header.extend_from_slice(&(len as u64).to_be_bytes());
    }
    writer.write_all(&header)?;
    if !payload.is_empty() {
        writer.write_all(payload)?;
    }
    writer.flush()
}

/// Computes `Sec-WebSocket-Accept` per RFC 6455 Section 1.3 (`Base64(SHA-1(key || GUID))`).
pub fn compute_accept_key(client_key: &str) -> String {
    let mut input = Vec::with_capacity(client_key.len() + WS_GUID.len());
    input.extend_from_slice(client_key.as_bytes());
    input.extend_from_slice(WS_GUID.as_bytes());
    let digest = sha1(&input);
    base64::engine::general_purpose::STANDARD.encode(digest)
}

/// Minimal RFC 3174 SHA-1 used strictly for RFC 6455 `Sec-WebSocket-Accept` handshake header.
/// Never used for cryptography or message authentication.
fn sha1(data: &[u8]) -> [u8; 20] {
    let mut h0: u32 = 0x67452301;
    let mut h1: u32 = 0xEFCDAB89;
    let mut h2: u32 = 0x98BADCFE;
    let mut h3: u32 = 0x10325476;
    let mut h4: u32 = 0xC3D2E1F0;

    let bit_len = (data.len() as u64).wrapping_mul(8);
    let mut padded = data.to_vec();
    padded.push(0x80);
    while (padded.len() % 64) != 56 {
        padded.push(0);
    }
    padded.extend_from_slice(&bit_len.to_be_bytes());

    for chunk in padded.as_chunks::<64>().0 {
        let mut w = [0u32; 80];
        for (i, word) in chunk.as_chunks::<4>().0.iter().enumerate() {
            w[i] = u32::from_be_bytes(*word);
        }
        for i in 16..80 {
            w[i] = (w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16]).rotate_left(1);
        }

        let (mut a, mut b, mut c, mut d, mut e) = (h0, h1, h2, h3, h4);
        for (i, &wi) in w.iter().enumerate() {
            let (f, k) = match i {
                0..=19 => ((b & c) | ((!b) & d), 0x5A827999u32),
                20..=39 => (b ^ c ^ d, 0x6ED9EBA1u32),
                40..=59 => ((b & c) | (b & d) | (c & d), 0x8F1BBCDCu32),
                _ => (b ^ c ^ d, 0xCA62C1D6u32),
            };
            let temp = a
                .rotate_left(5)
                .wrapping_add(f)
                .wrapping_add(e)
                .wrapping_add(k)
                .wrapping_add(wi);
            e = d;
            d = c;
            c = b.rotate_left(30);
            b = a;
            a = temp;
        }
        h0 = h0.wrapping_add(a);
        h1 = h1.wrapping_add(b);
        h2 = h2.wrapping_add(c);
        h3 = h3.wrapping_add(d);
        h4 = h4.wrapping_add(e);
    }

    let mut out = [0u8; 20];
    out[0..4].copy_from_slice(&h0.to_be_bytes());
    out[4..8].copy_from_slice(&h1.to_be_bytes());
    out[8..12].copy_from_slice(&h2.to_be_bytes());
    out[12..16].copy_from_slice(&h3.to_be_bytes());
    out[16..20].copy_from_slice(&h4.to_be_bytes());
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rfc6455_accept_key_vector() {
        // Official RFC 6455 Section 1.3 test vector.
        assert_eq!(
            compute_accept_key("dGhlIHNhbXBsZSBub25jZQ=="),
            "s3pPLMBiTxaQ9kYGzzhZRbK+xOo="
        );
    }
}
