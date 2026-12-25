FROM python:3.12-slim

WORKDIR /srv/kaya-backend
COPY requirements.txt requirements-inference.txt ./
# Inference extras are heavy; install them in the image only when weights will be provided.
RUN pip install --no-cache-dir -r requirements.txt
COPY app ./app

ENV KAYA_MODELS_DIR=/srv/kaya-backend/models
EXPOSE 8000
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
