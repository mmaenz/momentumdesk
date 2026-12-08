# Starts/stops one IBKR gateway container per user (see manager.py). Standard library only.
FROM python:3.13-alpine
WORKDIR /app
COPY manager.py .
ENV PYTHONUNBUFFERED=1
EXPOSE 8090
HEALTHCHECK --interval=30s --timeout=3s CMD wget -q -O /dev/null http://127.0.0.1:8090/health || exit 1
CMD ["python", "-I", "manager.py"]
