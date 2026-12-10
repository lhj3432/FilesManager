package me.minetsh.imaging;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.text.TextUtils;

import me.minetsh.imaging.core.IMGMode;
import me.minetsh.imaging.core.IMGText;
import me.minetsh.imaging.core.file.IMGAssetFileDecoder;
import me.minetsh.imaging.core.file.IMGDecoder;
import me.minetsh.imaging.core.file.IMGFileDecoder;
import me.minetsh.imaging.core.util.IMGUtils;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Locale;

/**
 * Created by felix on 2017/11/14 下午2:26.
 *
 * 集成到 com.files.manager 时的调整：
 * - 支持直接传入文件路径（EXTRA_IMAGE_PATH），避免 file:// Uri 跨进程传递问题；
 * - 解码上限由 1024 提升到 4096，避免编辑后照片分辨率明显下降，并做 OOM 回退；
 * - 保存时按目标文件扩展名保持 PNG / WebP / JPEG 格式，并检查压缩结果。
 */
public class IMGEditActivity extends IMGEditBaseActivity {

    private static final int MAX_WIDTH = 4096;

    private static final int MAX_HEIGHT = 4096;

    public static final String EXTRA_IMAGE_URI = "IMAGE_URI";

    public static final String EXTRA_IMAGE_SAVE_PATH = "IMAGE_SAVE_PATH";

    public static final String EXTRA_IMAGE_PATH = "IMAGE_PATH";

    @Override
    public void onCreated() {

    }

    @Override
    public Bitmap getBitmap() {
        Intent intent = getIntent();
        if (intent == null) {
            return null;
        }

        Uri uri = intent.getParcelableExtra(EXTRA_IMAGE_URI);
        String imagePath = intent.getStringExtra(EXTRA_IMAGE_PATH);
        if (!TextUtils.isEmpty(imagePath)) {
            uri = Uri.fromFile(new File(imagePath));
        }
        if (uri == null) {
            return null;
        }

        IMGDecoder decoder = null;

        String path = uri.getPath();
        String scheme = uri.getScheme();
        if (!TextUtils.isEmpty(path) && scheme != null) {
            switch (scheme) {
                case "asset":
                    decoder = new IMGAssetFileDecoder(this, uri);
                    break;
                case "file":
                    decoder = new IMGFileDecoder(uri);
                    break;
            }
        }

        if (decoder == null) {
            return null;
        }

        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 1;
        options.inJustDecodeBounds = true;

        decoder.decode(options);

        if (options.outWidth > MAX_WIDTH) {
            options.inSampleSize = IMGUtils.inSampleSize(Math.round(1f * options.outWidth / MAX_WIDTH));
        }

        if (options.outHeight > MAX_HEIGHT) {
            options.inSampleSize = Math.max(options.inSampleSize,
                    IMGUtils.inSampleSize(Math.round(1f * options.outHeight / MAX_HEIGHT)));
        }

        options.inJustDecodeBounds = false;

        Bitmap bitmap;
        try {
            bitmap = decoder.decode(options);
        } catch (OutOfMemoryError e) {
            options.inSampleSize *= 2;
            bitmap = decoder.decode(options);
        }
        return bitmap;
    }

    @Override
    public void onText(IMGText text) {
        mImgView.addStickerText(text);
    }

    @Override
    public void onModeClick(IMGMode mode) {
        IMGMode cm = mImgView.getMode();
        if (cm == mode) {
            mode = IMGMode.NONE;
        }
        mImgView.setMode(mode);
        updateModeUI();

        if (mode == IMGMode.CLIP) {
            setOpDisplay(OP_CLIP);
        }
    }

    @Override
    public void onUndoClick() {
        IMGMode mode = mImgView.getMode();
        if (mode == IMGMode.DOODLE) {
            mImgView.undoDoodle();
        } else if (mode == IMGMode.MOSAIC) {
            mImgView.undoMosaic();
        }
    }

    @Override
    public void onCancelClick() {
        setResult(RESULT_CANCELED);
        finish();
    }

    @Override
    public void onDoneClick() {
        String path = getIntent().getStringExtra(EXTRA_IMAGE_SAVE_PATH);
        if (!TextUtils.isEmpty(path)) {
            Bitmap bitmap = mImgView.saveBitmap();
            if (bitmap != null) {
                Bitmap.CompressFormat format = getSaveFormat(path);
                int quality = format == Bitmap.CompressFormat.PNG ? 100 : 90;
                boolean saved = false;
                try (FileOutputStream fout = new FileOutputStream(path)) {
                    saved = bitmap.compress(format, quality, fout);
                } catch (IOException e) {
                    e.printStackTrace();
                }
                if (saved) {
                    setResult(RESULT_OK);
                    finish();
                    return;
                }
            }
        }
        setResult(RESULT_CANCELED);
        finish();
    }

    private static Bitmap.CompressFormat getSaveFormat(String path) {
        String lowerPath = path.toLowerCase(Locale.US);
        if (lowerPath.endsWith(".png")) {
            return Bitmap.CompressFormat.PNG;
        }
        if (lowerPath.endsWith(".webp")) {
            return Bitmap.CompressFormat.WEBP;
        }
        return Bitmap.CompressFormat.JPEG;
    }

    @Override
    public void onCancelClipClick() {
        mImgView.cancelClip();
        setOpDisplay(mImgView.getMode() == IMGMode.CLIP ? OP_CLIP : OP_NORMAL);
    }

    @Override
    public void onDoneClipClick() {
        mImgView.doClip();
        setOpDisplay(mImgView.getMode() == IMGMode.CLIP ? OP_CLIP : OP_NORMAL);
    }

    @Override
    public void onResetClipClick() {
        mImgView.resetClip();
    }

    @Override
    public void onRotateClipClick() {
        mImgView.doRotate();
    }

    @Override
    public void onColorChanged(int checkedColor) {
        mImgView.setPenColor(checkedColor);
    }
}
