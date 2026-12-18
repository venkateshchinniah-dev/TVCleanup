FROM python:3.12-alpine

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    YTG_HOST=0.0.0.0 \
    YTG_PORT=8765 \
    YTG_DISCOVERY_PORT=8766 \
    YTG_DATA_DIR=/data

WORKDIR /app

COPY server.py /app/server.py
COPY static /app/static

RUN mkdir -p /data && adduser -D -u 1000 ytg && chown -R ytg:ytg /app /data
USER ytg

EXPOSE 8765/tcp 8766/udp
VOLUME ["/data"]

HEALTHCHECK --interval=30s --timeout=5s --start-period=5s --retries=3 \
  CMD python3 -c "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8765/api/health', timeout=3)" || exit 1

CMD ["python3", "/app/server.py"]
