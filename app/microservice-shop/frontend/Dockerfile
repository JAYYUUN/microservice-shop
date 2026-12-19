FROM nginxinc/nginx-unprivileged:stable-alpine

COPY nginx.eks.conf /etc/nginx/conf.d/default.conf
COPY dist/ /usr/share/nginx/html/
