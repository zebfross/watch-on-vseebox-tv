package com.chuangkevideo.bean;

import android.os.Parcel;
import android.os.Parcelable;

/** Heat VOD's own Movie, field for field in its parcel order (decompiled
 *  com.chuangkevideo.bean.Movie.writeToParcel), so Heat VOD can read it. */
public class Movie implements Parcelable {
    public String contentId = "", casts = "", descriptionEn = "", duration = "", genre = "",
            imageBasePath = "", imageLargeScreen = "", imagePortraitSmall = "", releaseDate = "", titleEn = "";
    public int type, releaseYear, movieSourceType = 500;
    public String urls = "", vtts = "";
    public double scoreDouble;
    public long lut, playPosition;
    public int quality;
    public String seriesId = "";
    public int seasonIndex, episodeIndex;

    public Movie() {}

    @Override public int describeContents() { return 0; }

    @Override public void writeToParcel(Parcel p, int flags) {
        p.writeString(contentId); p.writeString(casts); p.writeString(descriptionEn); p.writeString(duration);
        p.writeString(genre); p.writeString(imageBasePath); p.writeString(imageLargeScreen);
        p.writeString(imagePortraitSmall); p.writeString(releaseDate); p.writeString(titleEn);
        p.writeInt(type); p.writeInt(releaseYear); p.writeInt(movieSourceType);
        p.writeString(urls); p.writeString(vtts); p.writeDouble(scoreDouble);
        p.writeLong(lut); p.writeLong(playPosition); p.writeInt(quality);
        p.writeString(seriesId); p.writeInt(seasonIndex); p.writeInt(episodeIndex);
    }

    public static final Creator<Movie> CREATOR = new Creator<Movie>() {
        public Movie createFromParcel(Parcel in) { return new Movie(); }
        public Movie[] newArray(int n) { return new Movie[n]; }
    };
}
