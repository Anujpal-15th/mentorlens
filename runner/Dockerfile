# The sandbox for one run. Build: docker build -t mentorlens-runner runner
FROM python:3.13-slim
COPY harness.py /harness.py
USER 1000
ENTRYPOINT ["python", "-I", "-S", "/harness.py"]
