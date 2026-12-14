FROM golang:1.27 AS build
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY *.go VERSION ./
COPY web/ web/
RUN CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o /yatdg .

FROM gcr.io/distroless/static-debian12:nonroot
COPY --from=build /yatdg /yatdg
EXPOSE 8080
ENTRYPOINT ["/yatdg"]
