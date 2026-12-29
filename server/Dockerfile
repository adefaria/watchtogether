FROM node:22-alpine

WORKDIR /app

COPY package.json package-lock.json* ./
RUN npm install --omit=dev

COPY src ./src

ENV PORT=8090
ENV DATA_FILE=/data/rooms.json
VOLUME ["/data"]

EXPOSE 8090

CMD ["node", "src/index.js"]
