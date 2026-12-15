package io.github.jardeldasilvaesilva.cadernoestudos;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Jardel Notes flutuante: botão arrastável sobre outros apps.
 * Toque no botão abre/fecha a camada transparente de rabisco + barra de
 * ferramentas (caneta, cor, borracha com tamanho, limpar, travar, fechar).
 * "Travar" deixa o toque passar para o app de baixo; toque no botão
 * flutuante destrava. Requer a permissão "exibir sobre outros apps".
 */
public class OverlayService extends Service {
    public static final String ACTION_STOP = "io.github.jardeldasilvaesilva.cadernoestudos.STOP_OVERLAY";
    private static final int NOTIF_ID = 42;
    private static final String CHANNEL = "jardel_notes_flutuante";

    private WindowManager wm;
    private TextView bubble;
    private WindowManager.LayoutParams bubbleParams;
    private DrawView drawView;
    private LinearLayout toolbar;
    private Button sizeLabel;
    private Button lockButton;
    private boolean drawingShown = false;
    private boolean locked = false;

    private final int[] colors = {
        Color.rgb(249, 115, 22), // laranja
        Color.rgb(220, 38, 38),  // vermelho
        Color.rgb(37, 99, 235),  // azul
        Color.rgb(22, 163, 74),  // verde
        Color.BLACK,
        Color.WHITE,
        Color.rgb(234, 179, 8)   // amarelo
    };
    private final String[] colorNames = {"Laranja", "Vermelho", "Azul", "Verde", "Preto", "Branco", "Amarelo"};
    private int colorIndex = 0;
    private final int[] sizesDp = {3, 5, 8, 12, 20, 32, 48};
    private int sizeIndex = 2; // 8dp
    private boolean eraser = false;

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        startForegroundWithNotification();
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Autorize \"exibir sobre outros apps\" para o Jardel Notes flutuante.", Toast.LENGTH_LONG).show();
            stopSelf();
            return;
        }
        buildDrawView();
        buildToolbar();
        buildBubble();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        removeView(bubble);
        removeView(toolbar);
        removeView(drawView);
        bubble = null; toolbar = null; drawView = null;
        super.onDestroy();
    }

    private void removeView(View v) {
        if (v != null && v.getParent() != null) {
            try { wm.removeView(v); } catch (Exception ignored) {}
        }
    }

    private void startForegroundWithNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Jardel Notes flutuante", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Botão flutuante para rabiscar sobre outros apps");
            nm.createNotificationChannel(ch);
        }
        Intent stop = new Intent(this, OverlayService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(this, 2, open,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? new Notification.Builder(this, CHANNEL)
            : new Notification.Builder(this);
        Notification n = b.setContentTitle("Jardel Notes flutuante")
            .setContentText("Toque no botão ✏️ para rabiscar sobre qualquer app.")
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentIntent(openPi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Fechar flutuante", stopPi)
            .setOngoing(true)
            .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    // ---------- botão flutuante ----------
    private void buildBubble() {
        bubble = new TextView(this);
        bubble.setText("✏️");
        bubble.setTextSize(26);
        bubble.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Color.rgb(249, 115, 22));
        bg.setStroke(dp(2), Color.WHITE);
        bubble.setBackground(bg);
        bubble.setElevation(dp(6));

        bubbleParams = new WindowManager.LayoutParams(
            dp(58), dp(58), overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT);
        bubbleParams.gravity = Gravity.TOP | Gravity.START;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        bubbleParams.x = dm.widthPixels - dp(74);
        bubbleParams.y = dm.heightPixels / 3;

        bubble.setOnTouchListener(new View.OnTouchListener() {
            private int startX, startY;
            private float touchX, touchY;
            private boolean moved;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = bubbleParams.x; startY = bubbleParams.y;
                        touchX = e.getRawX(); touchY = e.getRawY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(e.getRawX() - touchX);
                        int dy = Math.round(e.getRawY() - touchY);
                        if (Math.abs(dx) > dp(8) || Math.abs(dy) > dp(8)) moved = true;
                        if (moved) {
                            DisplayMetrics m = getResources().getDisplayMetrics();
                            bubbleParams.x = Math.max(0, Math.min(m.widthPixels - dp(58), startX + dx));
                            bubbleParams.y = Math.max(0, Math.min(m.heightPixels - dp(58), startY + dy));
                            wm.updateViewLayout(bubble, bubbleParams);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved) onBubbleTap();
                        return true;
                    default:
                        return false;
                }
            }
        });
        wm.addView(bubble, bubbleParams);
        Toast.makeText(this, "Jardel Notes flutuante ligado. Toque no ✏️ para rabiscar.", Toast.LENGTH_SHORT).show();
    }

    private void onBubbleTap() {
        if (locked) {
            setLocked(false);
            Toast.makeText(this, "Destravado: pode rabiscar.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (drawingShown) hideDrawing(); else showDrawing();
    }

    // ---------- camada de rabisco ----------
    private void buildDrawView() {
        drawView = new DrawView(this);
        drawView.setStrokeColor(colors[colorIndex]);
        drawView.setStrokeWidthPx(dp(sizesDp[sizeIndex]));
    }

    private WindowManager.LayoutParams layerParams(boolean passThrough) {
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        if (passThrough) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            overlayType(), flags, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        return p;
    }

    private void showDrawing() {
        if (drawView.getParent() == null) wm.addView(drawView, layerParams(locked));
        if (toolbar.getParent() == null) {
            WindowManager.LayoutParams tp = layerParams(locked);
            tp.width = WindowManager.LayoutParams.MATCH_PARENT;
            tp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            wm.addView(toolbar, tp);
        }
        drawingShown = true;
        bubble.setText("✖");
    }

    private void hideDrawing() {
        removeView(toolbar);
        removeView(drawView);
        drawingShown = false;
        bubble.setText("✏️");
    }

    private void setLocked(boolean value) {
        locked = value;
        if (lockButton != null) lockButton.setText(locked ? "🔓 Destravar" : "🔒 Travar");
        if (drawingShown) {
            if (drawView.getParent() != null) wm.updateViewLayout(drawView, layerParams(locked));
            WindowManager.LayoutParams tp = layerParams(locked);
            tp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            if (toolbar.getParent() != null) wm.updateViewLayout(toolbar, tp);
            toolbar.setAlpha(locked ? 0.45f : 1f);
        }
        if (locked) {
            Toast.makeText(this, "Travado: o toque passa para o app de baixo. Toque no ✖ para destravar.", Toast.LENGTH_LONG).show();
        }
    }

    // ---------- barra de ferramentas ----------
    private Button toolButton(String text, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(14);
        b.setAllCaps(false);
        b.setMinHeight(dp(52));
        b.setOnClickListener(click);
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.width = 0;
        lp.height = dp(52);
        lp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
        lp.setMargins(dp(2), dp(2), dp(2), dp(2));
        b.setLayoutParams(lp);
        return b;
    }

    private void refreshToolState(Button penBtn, Button eraserBtn, Button colorBtn) {
        penBtn.setText(eraser ? "✏️ Caneta" : "✏️ Caneta ✓");
        eraserBtn.setText(eraser ? "🧽 Borracha ✓" : "🧽 Borracha");
        colorBtn.setText("🎨 " + colorNames[colorIndex]);
        sizeLabel.setText("Tamanho " + sizesDp[sizeIndex]);
        drawView.setEraser(eraser);
        drawView.setStrokeColor(colors[colorIndex]);
        drawView.setStrokeWidthPx(dp(sizesDp[sizeIndex]));
    }

    private void buildToolbar() {
        toolbar = new LinearLayout(this);
        toolbar.setOrientation(LinearLayout.VERTICAL);
        toolbar.setBackgroundColor(Color.argb(235, 8, 63, 58));
        toolbar.setPadding(dp(6), dp(28), dp(6), dp(6));

        TextView title = new TextView(this);
        title.setText("Jardel Notes — rabisque sobre a tela");
        title.setTextColor(Color.WHITE);
        title.setTextSize(15);
        title.setGravity(Gravity.CENTER);
        toolbar.addView(title);

        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(4);
        toolbar.addView(grid);

        final Button[] refs = new Button[3];
        Button pen = toolButton("✏️ Caneta ✓", v -> { eraser = false; refreshToolState(refs[0], refs[1], refs[2]); });
        Button eraserBtn = toolButton("🧽 Borracha", v -> { eraser = true; refreshToolState(refs[0], refs[1], refs[2]); });
        Button color = toolButton("🎨 " + colorNames[colorIndex], v -> {
            colorIndex = (colorIndex + 1) % colors.length;
            eraser = false;
            refreshToolState(refs[0], refs[1], refs[2]);
        });
        refs[0] = pen; refs[1] = eraserBtn; refs[2] = color;

        Button smaller = toolButton("➖ Menor", v -> {
            if (sizeIndex > 0) sizeIndex--;
            refreshToolState(refs[0], refs[1], refs[2]);
        });
        sizeLabel = toolButton("Tamanho " + sizesDp[sizeIndex], v -> {});
        Button bigger = toolButton("➕ Maior", v -> {
            if (sizeIndex < sizesDp.length - 1) sizeIndex++;
            refreshToolState(refs[0], refs[1], refs[2]);
        });
        Button clear = toolButton("🗑️ Limpar", v -> drawView.clearAll());
        lockButton = toolButton("🔒 Travar", v -> setLocked(!locked));
        Button close = toolButton("✖ Fechar", v -> stopSelf());

        grid.addView(pen);
        grid.addView(color);
        grid.addView(eraserBtn);
        grid.addView(clear);
        grid.addView(smaller);
        grid.addView(sizeLabel);
        grid.addView(bigger);
        grid.addView(lockButton);
        // última linha: fechar ocupando a largura toda
        GridLayout.LayoutParams closeLp = new GridLayout.LayoutParams();
        closeLp.width = 0;
        closeLp.height = dp(52);
        closeLp.columnSpec = GridLayout.spec(0, 4, 1f);
        closeLp.setMargins(dp(2), dp(2), dp(2), dp(2));
        close.setLayoutParams(closeLp);
        grid.addView(close);
    }

    // ---------- vista de desenho (bitmap, borracha apaga de verdade) ----------
    static class DrawView extends View {
        private Bitmap bitmap;
        private Canvas bitmapCanvas;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private float lastX, lastY;
        private boolean drawing = false;
        private boolean eraserMode = false;

        DrawView(Context ctx) {
            super(ctx);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            setLayerType(LAYER_TYPE_SOFTWARE, null);
        }

        void setStrokeColor(int color) { paint.setColor(color); }
        void setStrokeWidthPx(float px) { paint.setStrokeWidth(px); }
        void setEraser(boolean value) {
            eraserMode = value;
            paint.setXfermode(value ? new PorterDuffXfermode(PorterDuff.Mode.CLEAR) : null);
        }

        void clearAll() {
            if (bitmap != null) bitmap.eraseColor(Color.TRANSPARENT);
            invalidate();
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            super.onSizeChanged(w, h, oldW, oldH);
            if (w <= 0 || h <= 0) return;
            Bitmap fresh = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(fresh);
            if (bitmap != null) c.drawBitmap(bitmap, 0, 0, null);
            bitmap = fresh;
            bitmapCanvas = c;
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (bitmap != null) canvas.drawBitmap(bitmap, 0, 0, null);
            if (drawing) canvas.drawPath(path, paint);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    path.reset();
                    path.moveTo(x, y);
                    lastX = x; lastY = y;
                    drawing = true;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    path.quadTo(lastX, lastY, (x + lastX) / 2f, (y + lastY) / 2f);
                    lastX = x; lastY = y;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    path.lineTo(x, y);
                    if (bitmapCanvas != null) bitmapCanvas.drawPath(path, paint);
                    // ponto único (toque rápido) também marca
                    if (bitmapCanvas != null) {
                        Paint dot = new Paint(paint);
                        dot.setStyle(Paint.Style.FILL);
                        bitmapCanvas.drawCircle(x, y, Math.max(1f, paint.getStrokeWidth() / 2f), dot);
                    }
                    path.reset();
                    drawing = false;
                    invalidate();
                    return true;
                default:
                    return false;
            }
        }
    }
}
