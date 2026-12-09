import asyncio
import re

async def handle(reader, writer):
    writer.write(b"220 roomly-ci SMTP ready\r\n")
    await writer.drain()
    while True:
        line = await reader.readline()
        if not line:
            break
        command = line.decode("utf-8", "replace").strip()
        upper = command.upper()
        if upper.startswith("EHLO") or upper.startswith("HELO"):
            writer.write(b"250-roomly-ci\r\n250 AUTH PLAIN\r\n")
        elif upper.startswith("AUTH "):
            writer.write(b"235 2.7.0 authenticated\r\n")
        elif upper.startswith("MAIL FROM") or upper.startswith("RCPT TO"):
            writer.write(b"250 2.1.0 OK\r\n")
        elif upper == "DATA":
            writer.write(b"354 end with <CRLF>.<CRLF>\r\n")
            await writer.drain()
            payload = await reader.readuntil(b"\r\n.\r\n")
            match = re.search(rb"(?<![0-9])[0-9]{6}(?![0-9])", payload)
            if match:
                with open("/tmp/roomly-verification-code", "w", encoding="ascii") as output:
                    output.write(match.group().decode("ascii"))
            writer.write(b"250 2.0.0 queued\r\n")
        elif upper == "QUIT":
            writer.write(b"221 2.0.0 bye\r\n")
            await writer.drain()
            break
        else:
            writer.write(b"250 OK\r\n")
        await writer.drain()
    writer.close()
    await writer.wait_closed()

async def main():
    server = await asyncio.start_server(handle, "127.0.0.1", 2525)
    async with server:
        await server.serve_forever()

if __name__ == "__main__":
    asyncio.run(main())
