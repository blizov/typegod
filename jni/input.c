/*
 * Читает клавиатуру и мышь из /dev/input. stdin: 'g' захватить всё, 'm' только мышь, 'u' отпустить.
 * stdout: двоичные записи по 16 байт, одна write() на пачку событий.
 */
#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <poll.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/resource.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

#define MAX 64
#define BATCH 64
#define STATUS 100  /* служебная запись: клавиатуры, мыши, сбои захвата */

struct record { uint16_t type, code; int32_t value; int64_t usec; };
_Static_assert(sizeof(struct record) == 16, "формат записи должен совпадать с Server.java");

static int fds[MAX];
static char monotonic[MAX];
static char kind[MAX];      /* 1 клавиатура, 2 мышь */
static char refused[MAX];   /* не удалось захватить */
static int grabbed;
static char owned[MAX];      /* это устройство сейчас захвачено нами */
static struct input_id ids[MAX];
static char typed[MAX];     /* с устройства уже приходила обычная клавиша */
static char skipped[MAX][80];   /* чтобы писать о пропущенном один раз */

static int has(const unsigned char *bits, int n) { return bits[n / 8] & (1 << (n % 8)); }

static void grab(int i) {
    refused[i] = 0;
    if (fds[i] < 0) return;
    /* grabbed: 0 ничего, 1 всё, 2 только мышь (свой курсор, пока маппер остановлен) */
    int want = grabbed == 1 || (grabbed == 2 && (kind[i] & 2));
    if (want == owned[i]) return;   /* повторный захват того же устройства ядро считает ошибкой */
    if (ioctl(fds[i], EVIOCGRAB, want ? (void *)1 : (void *)0) == 0) {
        owned[i] = (char)want;
    } else if (want) {
        perror("захват устройства");
        refused[i] = 1;
    }
}

/* Игровые мыши объявляют у себя ещё и клавиатуру с тем же USB-номером. */
static int part_of_mouse(int i) {
    for (int j = 0; j < MAX; j++)
        if (fds[j] >= 0 && (kind[j] & 2) && ids[j].vendor == ids[i].vendor
                && ids[j].product == ids[i].product)
            return 1;
    return 0;
}

/* Сообщает серверу, что найдено, только когда что-то изменилось. */
static int report(void) {
    static int last_keyboards = -1, last_mice = -1, last_failed = -1;
    int keyboards = 0, mice = 0, failed = 0;
    for (int i = 0; i < MAX; i++) {
        if (fds[i] < 0) continue;
        /* у комбо-приёмника USB-номер общий: засчитываем после первого нажатия */
        keyboards += typed[i] || ((kind[i] & 1) && !part_of_mouse(i));
        mice += (kind[i] >> 1) & 1;
        failed += refused[i];
    }
    if (keyboards == last_keyboards && mice == last_mice && failed == last_failed) return 0;
    last_keyboards = keyboards;
    last_mice = mice;
    last_failed = failed;
    struct record r = {STATUS, (uint16_t)keyboards, mice, failed};
    return write(1, &r, sizeof r) < 0 ? -1 : 0;
}

/* Многие клавиатуры шлют часть клавиш отдельным USB-интерфейсом без полного набора букв. */
static int external_keys(int fd, const unsigned char *keys) {
    struct input_id id = {0};
    if (ioctl(fd, EVIOCGID, &id) < 0 || (id.bustype != BUS_USB && id.bustype != BUS_BLUETOOTH))
        return 0;   /* кнопки самого телефона не трогаем */
    for (int k = KEY_ESC; k < BTN_MISC; k++)
        if (has(keys, k)) return 1;
    return 0;
}

static void scan(void) {
    for (int i = 0; i < MAX; i++) {
        if (fds[i] >= 0) continue;
        char path[64];
        snprintf(path, sizeof path, "/dev/input/event%d", i);
        int fd = open(path, O_RDONLY | O_NONBLOCK);
        if (fd < 0) continue;
        unsigned char keys[KEY_MAX / 8 + 1], rel[REL_MAX / 8 + 1];
        memset(keys, 0, sizeof keys);
        memset(rel, 0, sizeof rel);
        ioctl(fd, EVIOCGBIT(EV_KEY, sizeof keys), keys);
        ioctl(fd, EVIOCGBIT(EV_REL, sizeof rel), rel);
        int keyboard = has(keys, KEY_W) && has(keys, KEY_SPACE);
        int mouse = has(keys, BTN_LEFT) && has(rel, REL_X);
        if (keyboard || mouse || external_keys(fd, keys)) {
            int clock = CLOCK_MONOTONIC;        /* те же часы, что System.nanoTime() */
            monotonic[i] = ioctl(fd, EVIOCSCLOCKID, &clock) == 0;
            fds[i] = fd;
            typed[i] = 0;
            owned[i] = 0;
            skipped[i][0] = 0;
            memset(&ids[i], 0, sizeof ids[i]);
            ioctl(fd, EVIOCGID, &ids[i]);
            kind[i] = (char)((keyboard ? 1 : 0) | (mouse ? 2 : 0));
            grab(i);
            char name[80] = "?";
            ioctl(fd, EVIOCGNAME(sizeof name - 1), name);
            fprintf(stderr, "event%d %s: %s\n", i,
                    mouse ? "мышь" : keyboard ? "клавиатура" : "доп. клавиши", name);
        } else {
            char name[80] = "?";
            ioctl(fd, EVIOCGNAME(sizeof name - 1), name);
            if (strcmp(name, skipped[i])) {
                fprintf(stderr, "event%d пропущено: %s\n", i, name);
                memcpy(skipped[i], name, sizeof name);
            }
            close(fd);
        }
    }
}

/* Пересылает только то, что нужно серверу: нажатия без автоповтора и движение X/Y. */
static int forward(int i) {
    struct input_event in[BATCH];
    struct record out[BATCH];
    ssize_t n;
    while ((n = read(fds[i], in, sizeof in)) > 0) {
        int count = 0;
        for (int k = 0; k < n / (ssize_t)sizeof *in; k++) {
            const struct input_event *e = &in[k];
            int key = e->type == EV_KEY && e->value != 2;
            int motion = e->type == EV_REL
                    && (e->code == REL_X || e->code == REL_Y || e->code == REL_WHEEL);
            if (!key && !motion) continue;
            if (key && e->value == 1 && e->code >= KEY_ESC && e->code < BTN_MISC) typed[i] = 1;
            out[count].type = e->type;
            out[count].code = e->code;
            out[count].value = e->value;
            out[count].usec = monotonic[i]
                    ? (int64_t)e->time.tv_sec * 1000000 + e->time.tv_usec : 0;
            count++;
        }
        if (count && write(1, out, count * sizeof *out) < 0) return -1;
    }
    return 0;
}

/* Появилось или пропало устройство? Дешевле, чем открывать все узлы каждые 2 секунды. */
static int devices_changed(void) {
    static struct timespec seen;
    struct stat s;
    if (stat("/dev/input", &s) < 0) return 0;
    if (s.st_mtim.tv_sec == seen.tv_sec && s.st_mtim.tv_nsec == seen.tv_nsec) return 0;
    seen = s.st_mtim;
    return 1;
}

/* "kminput diag": все устройства и какие клавиши с них приходят за 15 секунд. Отчёт для человека. */
static int diag(void) {
    static struct pollfd p[MAX];
    static char names[MAX][80];
    static int moves[MAX];
    int presses = 0;
    setvbuf(stdout, NULL, _IOLBF, 0);
    printf("== Устройства\n");
    for (int i = 0; i < MAX; i++) {
        char path[64];
        snprintf(path, sizeof path, "/dev/input/event%d", i);
        p[i].events = POLLIN;
        p[i].fd = open(path, O_RDONLY | O_NONBLOCK);
        if (p[i].fd < 0) {
            if (errno != ENOENT) printf("event%d: не открыть (%s)\n", i, strerror(errno));
            continue;
        }
        unsigned char keys[KEY_MAX / 8 + 1], rel[REL_MAX / 8 + 1];
        memset(keys, 0, sizeof keys);
        memset(rel, 0, sizeof rel);
        struct input_id id = {0};
        strcpy(names[i], "?");
        ioctl(p[i].fd, EVIOCGNAME(sizeof names[i] - 1), names[i]);
        ioctl(p[i].fd, EVIOCGID, &id);
        ioctl(p[i].fd, EVIOCGBIT(EV_KEY, sizeof keys), keys);
        ioctl(p[i].fd, EVIOCGBIT(EV_REL, sizeof rel), rel);
        int count = 0;
        for (int k = KEY_ESC; k < BTN_MISC; k++) if (has(keys, k)) count++;
        printf("event%d \"%s\" шина %d, %04x:%04x, клавиш %d, W %s, пробел %s, мышь %s\n",
               i, names[i], id.bustype, id.vendor, id.product, count,
               has(keys, KEY_W) ? "да" : "нет", has(keys, KEY_SPACE) ? "да" : "нет",
               has(keys, BTN_LEFT) && has(rel, REL_X) ? "да" : "нет");
        /* только внешние: захват экрана телефона мог бы оставить палец «залипшим» */
        if (id.bustype == BUS_USB || id.bustype == BUS_BLUETOOTH) {
            if (ioctl(p[i].fd, EVIOCGRAB, (void *)1) < 0)
                printf("   захват не дался: %s\n", strerror(errno));
            else
                ioctl(p[i].fd, EVIOCGRAB, (void *)0);
        }
    }
    printf("== Нажатия за 15 секунд\n");
    time_t end = time(NULL) + 15;
    while (time(NULL) < end) {
        if (poll(p, MAX, 200) <= 0) continue;
        for (int i = 0; i < MAX; i++) {
            if (!p[i].revents) continue;
            struct input_event in[BATCH];
            ssize_t n;
            while ((n = read(p[i].fd, in, sizeof in)) > 0) {
                for (int k = 0; k < n / (ssize_t)sizeof *in; k++) {
                    if (in[k].type == EV_REL) moves[i]++;
                    int code = in[k].code;
                    if (in[k].type == EV_KEY && in[k].value == 1
                            && (code < BTN_MISC || (code >= BTN_LEFT && code <= BTN_TASK))
                            && presses++ < 100)
                        printf("event%d \"%s\": код %d\n", i, names[i], code);
                }
            }
            if (p[i].revents & (POLLHUP | POLLERR)) {
                printf("event%d отключено\n", i);
                close(p[i].fd);
                p[i].fd = -1;
            }
        }
    }
    for (int i = 0; i < MAX; i++)
        if (moves[i]) printf("event%d \"%s\": движений %d\n", i, names[i], moves[i]);
    printf("Всего нажатий: %d\n", presses);
    return 0;
}

int main(int argc, char **argv) {
    if (argc > 1 && !strcmp(argv[1], "diag")) return diag();
    for (int i = 0; i < MAX; i++) fds[i] = -1;
    setpriority(PRIO_PROCESS, 0, -10);      /* может быть запрещено, тогда как есть */
    int rescans = 0;
    time_t last = 0;
    for (;;) {
        time_t now = time(NULL);
        if (devices_changed()) rescans = 3; /* права на новый узел выдаются не сразу */
        /* пока ввод не захвачен, дополнительно ищем раз в 2 с: вдруг изменение папки пропущено */
        if ((rescans > 0 && now != last) || (!grabbed && now - last >= 2)) {
            scan();
            if (rescans > 0) rescans--;
            last = now;
        }
        if (report() < 0) return 0;
        struct pollfd p[MAX + 1];
        p[0].fd = 0;
        p[0].events = POLLIN;
        for (int i = 0; i < MAX; i++) { p[i + 1].fd = fds[i]; p[i + 1].events = POLLIN; }
        if (poll(p, MAX + 1, 500) <= 0) continue;
        for (int i = 0; i < MAX; i++) {     /* сначала ввод, потом команды */
            if (!p[i + 1].revents) continue;
            if (forward(i) < 0) return 0;
            if (p[i + 1].revents & (POLLHUP | POLLERR)) {
                close(fds[i]);
                fds[i] = -1;
                fprintf(stderr, "event%d отключено\n", i);
            }
        }
        if (p[0].revents) {
            char c;
            if (read(0, &c, 1) <= 0) return 0;   /* сервер завершился */
            grabbed = c == 'g' ? 1 : c == 'm' ? 2 : 0;
            for (int i = 0; i < MAX; i++) grab(i);
            if (grabbed) scan();
        }
    }
}
